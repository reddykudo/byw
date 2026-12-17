package in.byw.contributor.history.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.application.ContributorEvents.Policy;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.history.domain.FinancialRules;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ContributorHistoryService {
    public record Financials(long grossAppreciationInPaise, long platformCommissionInPaise,
                      long netEarningsInPaise, String currency) {}
    public record Transaction(UUID orderId, OrderHistory.Appreciation appreciation, Financials financials,
                       OrderHistory.Appreciator appreciator, String paymentStatus,
                       Instant createdAt, Instant completedAt) {}
    public record Pagination(int limit, boolean hasMore, String nextCursor) {}
    public record TransactionPage(List<Transaction> transactions, Pagination pagination) {}
    public record DashboardTotals(String currency, long transactionCount, long grossAppreciationInPaise,
                           long platformCommissionInPaise, long netEarningsInPaise) {}
    public record Dashboard(DashboardTotals lifetime, DashboardTotals currentMonth) {}

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private final OrderHistory orderClient;
    private final PaymentHistory paymentClient;
    private final Clock clock;
    private final ContributorEvents events;

    public ContributorHistoryService(OrderHistory orderClient, PaymentHistory paymentClient,
                                     Clock clock, ContributorEvents events) {
        this.events = events;
        this.orderClient = orderClient;
        this.paymentClient = paymentClient;
        this.clock = clock;
    }

    public TransactionPage transactions(UUID contributorId, int limit, String cursor,
            String requestId, RequestDeadline deadline) {
        events.checking(Policy.TRANSACTION_LIST);
        events.progress(Policy.TRANSACTION_LIST, Step.CHECK_PAGINATION);
        if (limit < 1 || limit > 100 || (cursor != null && cursor.length() > 2048)) {
            throw new ContributorFailure.InvalidInput();
        }
        events.progress(Policy.TRANSACTION_LIST, Step.REQUEST_ORDER_PAGE);
        OrderHistory.TransactionPage orderPage = orderClient.list(contributorId, limit, cursor, requestId, deadline);
        events.progress(Policy.TRANSACTION_LIST, Step.VALIDATE_ORDER_PAGE);
        if (orderPage == null || orderPage.pagination() == null || orderPage.pagination().limit() != limit) {
            throw new InvalidHistory();
        }
        events.progress(Policy.TRANSACTION_LIST, Step.CHECK_ORDER_PRIVACY);
        validateOrderRows(orderPage.transactions(), limit);
        events.progress(Policy.TRANSACTION_LIST, Step.COLLECT_ORDER_REFERENCES);
        List<UUID> orderIds = orderPage.transactions().stream().map(OrderHistory.OrderTransaction::orderId).toList();
        Map<UUID, PaymentHistory.FinancialTransaction> financials = new HashMap<>();
        if (!orderIds.isEmpty()) {
            events.progress(Policy.TRANSACTION_LIST, Step.REQUEST_PAYMENT_BATCH);
            PaymentHistory.BatchSummary summary = paymentClient.batch(contributorId, orderIds, requestId, deadline);
            events.progress(Policy.TRANSACTION_LIST, Step.VERIFY_FINANCIAL_ROWS);
            financials = validateFinancialRows(orderIds, summary);
        } else {
            events.progress(Policy.TRANSACTION_LIST, Step.SKIP_PAYMENT_BATCH);
        }
        events.progress(Policy.TRANSACTION_LIST, Step.ASSEMBLE_PAGE);
        List<Transaction> transactions = new ArrayList<>();
        for (OrderHistory.OrderTransaction order : orderPage.transactions()) {
            transactions.add(project(order, financials.get(order.orderId())));
        }
        events.progress(Policy.TRANSACTION_LIST, Step.MAP_PAGINATION);
        OrderHistory.Pagination orderPagination = orderPage.pagination();
        var pagination = new Pagination(orderPagination.limit(), orderPagination.hasMore(), orderPagination.nextCursor());
        events.validated(Policy.TRANSACTION_LIST);
        return new TransactionPage(List.copyOf(transactions), pagination);
    }

    public Transaction transaction(UUID contributorId, UUID orderId,
            String requestId, RequestDeadline deadline) {
        events.checking(Policy.TRANSACTION_DETAIL);
        events.progress(Policy.TRANSACTION_DETAIL, Step.REQUEST_ORDER_DETAIL);
        OrderHistory.OrderTransaction order = orderClient.detail(contributorId, orderId, requestId, deadline);
        events.progress(Policy.TRANSACTION_DETAIL, Step.CHECK_ORDER_REFERENCE);
        if (order == null || !orderId.equals(order.orderId())) {
            throw new InvalidHistory();
        }
        events.progress(Policy.TRANSACTION_DETAIL, Step.CHECK_ORDER_PRIVACY);
        validateOrderRows(List.of(order), 1);
        events.progress(Policy.TRANSACTION_DETAIL, Step.REQUEST_PAYMENT_BATCH);
        PaymentHistory.BatchSummary summary = paymentClient.batch(contributorId, List.of(orderId), requestId, deadline);
        events.progress(Policy.TRANSACTION_DETAIL, Step.VERIFY_FINANCIAL_ROWS);
        Map<UUID, PaymentHistory.FinancialTransaction> financials = validateFinancialRows(List.of(orderId), summary);
        events.progress(Policy.TRANSACTION_DETAIL, Step.ASSEMBLE_DETAIL);
        Transaction result = project(order, financials.get(orderId));
        events.validated(Policy.TRANSACTION_DETAIL);
        return result;
    }

    public Dashboard dashboard(UUID contributorId,
            String requestId, RequestDeadline deadline) {
        events.checking(Policy.DASHBOARD);
        events.progress(Policy.DASHBOARD, Step.REQUEST_LIFETIME_TOTALS);
        PaymentHistory.DashboardSummary lifetime = paymentClient.dashboard(contributorId, null, null,
                requestId, deadline);
        events.progress(Policy.DASHBOARD, Step.CALCULATE_MONTH_BOUNDS);
        var firstDay = clock.instant().atZone(INDIA).toLocalDate().withDayOfMonth(1);
        Instant monthStart = firstDay.atStartOfDay(INDIA).toInstant();
        Instant nextMonthStart = firstDay.plusMonths(1).atStartOfDay(INDIA).toInstant();
        events.progress(Policy.DASHBOARD, Step.REQUEST_MONTH_TOTALS);
        PaymentHistory.DashboardSummary month = paymentClient.dashboard(contributorId, monthStart,
                nextMonthStart, requestId, deadline);
        events.progress(Policy.DASHBOARD, Step.VERIFY_LIFETIME_TOTALS);
        validateDashboard(lifetime);
        events.progress(Policy.DASHBOARD, Step.VERIFY_MONTH_TOTALS);
        validateDashboard(month);
        events.validated(Policy.DASHBOARD);
        return new Dashboard(totals(lifetime), totals(month));
    }

    private static void validateOrderRows(List<OrderHistory.OrderTransaction> rows, int limit) {
        if (rows == null || rows.size() > limit) {
            throw new InvalidHistory();
        }
        var seen = new HashSet<UUID>();
        Instant previousCompletedAt = null;
        for (OrderHistory.OrderTransaction row : rows) {
            if (row == null || row.orderId() == null || !seen.add(row.orderId())
                    || !"SUCCESSFUL".equals(row.paymentStatus())
                    || row.appreciation() == null || row.appreciation().name() == null
                    || row.appreciation().amountInPaise() <= 0 || row.appreciation().amountInPaise() % 100 != 0
                    || row.createdAt() == null || row.completedAt() == null
                    || row.completedAt().isBefore(row.createdAt())) {
                throw new InvalidHistory();
            }
            if (previousCompletedAt != null && row.completedAt().isAfter(previousCompletedAt)) {
                throw new InvalidHistory();
            }
            previousCompletedAt = row.completedAt();
            if (row.appreciator() == null || row.appreciator().anonymous()
                    && (row.appreciator().name() != null || row.appreciator().phone() != null
                    || row.appreciator().message() != null)) {
                throw new InvalidHistory();
            }
        }
    }

    private static Map<UUID, PaymentHistory.FinancialTransaction> validateFinancialRows(
            List<UUID> requestedIds, PaymentHistory.BatchSummary summary) {
        if (summary == null || !"INR".equals(summary.currency()) || summary.transactions() == null
                || summary.transactions().size() != requestedIds.size()) {
            throw new InvalidHistory();
        }
        Map<UUID, PaymentHistory.FinancialTransaction> rows = new HashMap<>();
        for (PaymentHistory.FinancialTransaction row : summary.transactions()) {
            if (row == null || row.orderId() == null || !requestedIds.contains(row.orderId())
                    || !FinancialRules.accountingBalances(row.grossAppreciationInPaise(), row.platformCommissionInPaise(),
                    row.netEarningsInPaise())
                    || rows.putIfAbsent(row.orderId(), row) != null) {
                throw new InvalidHistory();
            }
        }
        if (rows.size() != requestedIds.size()) throw new InvalidHistory();
        return rows;
    }

    private static Transaction project(OrderHistory.OrderTransaction order,
                                       PaymentHistory.FinancialTransaction money) {
        // The original appreciation stays fixed while signed ledger adjustments can change gross earnings.
        if (money == null) {
            throw new InvalidHistory();
        }
        return new Transaction(order.orderId(), order.appreciation(), new Financials(
                money.grossAppreciationInPaise(), money.platformCommissionInPaise(), money.netEarningsInPaise(), "INR"),
                order.appreciator(), order.paymentStatus(), order.createdAt(), order.completedAt());
    }

    private static void validateDashboard(PaymentHistory.DashboardSummary summary) {
        if (summary == null || !"INR".equals(summary.currency()) || summary.transactionCount() < 0
                || !FinancialRules.accountingBalances(summary.grossAppreciationInPaise(), summary.platformCommissionInPaise(),
                summary.netEarningsInPaise())) {
            throw new InvalidHistory();
        }
    }

    private static DashboardTotals totals(PaymentHistory.DashboardSummary summary) {
        return new DashboardTotals(summary.currency(), summary.transactionCount(), summary.grossAppreciationInPaise(),
                summary.platformCommissionInPaise(), summary.netEarningsInPaise());
    }
}
