package in.byw.payment.lifecycle;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.ProviderOrder;
import java.util.List;
import java.util.UUID;

interface RecoveryStore {
    void queue(UUID paymentOrderId, String providerPaymentId);
    PaymentState claim();

    // Recheck both revisions under lock before applying an observation.
    void record(PaymentState observed, ProviderOrder order, List<PaymentEvidence> payments,
                String requestId, boolean completeList);
}
