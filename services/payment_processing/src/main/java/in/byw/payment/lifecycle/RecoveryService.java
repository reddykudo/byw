package in.byw.payment.lifecycle;

import in.byw.payment.attempt.EvidenceFailure.EvidenceConflict;
import in.byw.payment.application.Deadline;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.*;
import in.byw.payment.provider.SignatureVerifier;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

public class RecoveryService {
    private final PaymentOrders store;
    private final RecoveryStore discovery;
    private final PaymentProvider provider;
    private final SignatureVerifier signatures;

    RecoveryService(PaymentOrders store, RecoveryStore discovery, PaymentProvider provider,
                    SignatureVerifier signatures) {
        this.store = store;
        this.discovery = discovery;
        this.provider = provider;
        this.signatures = signatures;
    }

    record Callback(UUID orderId, String providerOrderId, String providerPaymentId, String providerSignature) {
        @Override public String toString() { return "Checkout callback [redacted]"; }
    }

    boolean verify(Callback callback, String requestId) {
        var state = store.read(callback.orderId());
        if (!Objects.equals(state.providerOrderId(), callback.providerOrderId())) throw new PaymentFailure(CONFLICT);
        if (!signatures.verifyCheckout(state.providerOrderId(), callback.providerPaymentId(), callback.providerSignature())) {
            throw new PaymentFailure(INVALID_REQUEST);
        }
        if (state.accepted() != null) {
            if (!callback.providerPaymentId().equals(state.acceptedProviderId())) throw new PaymentFailure(CONFLICT);
            return true;
        }
        discovery.queue(state.paymentOrderId(), callback.providerPaymentId());
        try {
            var deadline = Deadline.after(Duration.ofSeconds(15));
            var current = store.read(state.orderId());
            var payment = provider.fetchPayment(callback.providerPaymentId(), deadline);
            if (!callback.providerPaymentId().equals(payment.providerPaymentId())
                    || !state.providerOrderId().equals(payment.providerOrderId())) throw new PaymentFailure(CONFLICT);
            var order = provider.fetchOrder(state.providerOrderId(), deadline);
            validate(current, order);
            discovery.record(current, order, List.of(payment), requestId, false);
            if (payment.amountInMinorUnits() != state.pricing().totalPayableInPaise() || !"INR".equals(payment.currency())
                    || (payment.status() == PaymentStatus.FAILED && payment.failedAt() != null)) throw new PaymentFailure(CONFLICT);
        } catch (EvidenceUnavailable unavailable) {
            return false;
        } catch (EvidenceConflict conflict) {
            throw new PaymentFailure(CONFLICT);
        }
        return callback.providerPaymentId().equals(store.read(state.orderId()).acceptedProviderId());
    }

    public void reconcile() {
        var state = discovery.claim();
        if (state == null) return;
        var deadline = Deadline.after(Duration.ofSeconds(25));
        var order = state.providerOrderId() == null ? provider.findByReceipt(state.orderId(), deadline)
                : provider.fetchOrder(state.providerOrderId(), deadline);
        validate(state, order);
        var payments = provider.listOrderPayments(order.providerOrderId(), deadline);
        discovery.record(state, order, payments, UUID.randomUUID().toString(), true);
    }

    private void validate(PaymentState state, ProviderOrder order) {
        if (!order.matches(new OrderRequest(state.orderId(), state.pricing().totalPayableInPaise(), "INR"))
                || (state.providerOrderId() != null && !order.providerOrderId().equals(state.providerOrderId()))) {
            throw new EvidenceConflict();
        }
    }

}
