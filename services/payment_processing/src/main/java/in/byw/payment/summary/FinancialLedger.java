package in.byw.payment.summary;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

interface FinancialLedger {
    record Amounts(UUID orderId, long count, long commission, long entitlement) {}
    List<Amounts> batch(UUID contributorId, List<UUID> orderIds);
    Amounts dashboard(UUID contributorId, Instant start, Instant end);
}
