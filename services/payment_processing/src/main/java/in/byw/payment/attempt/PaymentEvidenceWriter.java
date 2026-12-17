package in.byw.payment.attempt;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;

public interface PaymentEvidenceWriter {

    // Join the caller's locked transaction. All evidence writes share its commit.
    void apply(Connection connection, UUID paymentOrderId, PaymentEvidence evidence,
               String requestId, String source) throws SQLException;
}
