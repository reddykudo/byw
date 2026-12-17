package in.byw.payment.webhook;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;

public interface WebhookEvidenceHandler {
    final class MissingEventTime extends RuntimeException {}
    final class EvidenceConflict extends RuntimeException {}

    // Use the caller's transaction and locked aggregate. No HTTP calls or independent commits.
    void apply(Connection connection, UUID paymentOrderId, PaymentEvidence evidence, String requestId)
            throws SQLException;
}
