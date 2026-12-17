package in.byw.contributor.history.application;

import in.byw.contributor.application.RequestDeadline;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PaymentHistory {
    record FinancialTransaction(UUID orderId, long grossAppreciationInPaise,
                                long platformCommissionInPaise, long netEarningsInPaise) {}
    record BatchSummary(String currency, List<FinancialTransaction> transactions) {}
    record DashboardSummary(String currency, long transactionCount, long grossAppreciationInPaise,
                            long platformCommissionInPaise, long netEarningsInPaise) {}

    BatchSummary batch(UUID contributorId, List<UUID> orderIds, String requestId, RequestDeadline deadline);

    DashboardSummary dashboard(UUID contributorId, Instant periodStart, Instant periodEnd,
                               String requestId, RequestDeadline deadline);
}
