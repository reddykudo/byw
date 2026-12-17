package in.byw.payment.summary;

import in.byw.payment.summary.FinancialLedger.Amounts;
import java.time.Instant;
import java.util.*;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

class FinancialSummaryService {
    record Transaction(UUID orderId, long grossAppreciationInPaise, long platformCommissionInPaise,
                       long netEarningsInPaise) {}
    record Batch(String currency, List<Transaction> transactions) {}
    record Dashboard(String currency, long transactionCount, long grossAppreciationInPaise,
                     long platformCommissionInPaise, long netEarningsInPaise) {}

    private final FinancialLedger repository;

    FinancialSummaryService(FinancialLedger repository) { this.repository = repository; }

    Batch batch(UUID contributorId, List<UUID> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 100 || ids.stream().anyMatch(Objects::isNull)
                || new HashSet<>(ids).size() != ids.size()) throw new PaymentFailure(INVALID_REQUEST);
        Map<UUID, Transaction> transactions = new HashMap<>();
        for (Amounts row : repository.batch(contributorId, ids)) {
            var transaction = new Transaction(row.orderId(), Math.addExact(row.commission(), row.entitlement()),
                    row.commission(), row.entitlement());
            if (transactions.put(row.orderId(), transaction) != null) throw new PaymentFailure(INTERNAL_ERROR);
        }
        if (!transactions.keySet().equals(new HashSet<>(ids))) throw new PaymentFailure(NOT_FOUND);
        return new Batch("INR", ids.stream().map(transactions::get).toList());
    }

    Dashboard dashboard(UUID contributorId, Instant start, Instant end) {
        if ((start == null) != (end == null) || (start != null && !start.isBefore(end))) {
            throw new PaymentFailure(INVALID_REQUEST);
        }
        var row = repository.dashboard(contributorId, start, end);
        return new Dashboard("INR", row.count(), Math.addExact(row.commission(), row.entitlement()),
                row.commission(), row.entitlement());
    }
}
