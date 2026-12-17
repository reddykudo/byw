package in.byw.payment.lifecycle;

import in.byw.payment.application.Deadline;
import in.byw.payment.lifecycle.PaymentState.*;
import in.byw.payment.provider.PaymentProvider;
import java.time.Clock;
import java.util.UUID;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

class PaymentService {
    private final PaymentOrders store;
    private final Clock clock;
    private final String key;
    private final boolean reuse;
    private final PaymentProvider provider;

    PaymentService(PaymentOrders store, Clock clock, String key,
                   boolean reuse, PaymentProvider provider) {
        this.store = store;
        this.clock = clock;
        this.key = key;
        this.reuse = reuse;
        this.provider = provider;
    }

    Operation operation(UUID key) { return store.operation(key); }

    Status status(UUID id) {
        var state = store.read(id);
        boolean available = state.accountBound() && clock.instant().isBefore(state.expiresAt());
        Checkout checkout = available && state.phase().equals("CHECKOUT_READY") ? state.checkout(key) : null;
        return new Status(id, state.paymentOrderId(), state.contributorId(), state.phase(), state.revision(),
                available && retryable(state), checkout, state.accepted(), state.pricing(), state.expiresAt());
    }

    private boolean retryable(PaymentState state) {
        return reuse && state.accountBound() && state.definitive() && state.phase().equals("FAILED");
    }

    Retry retry(UUID orderId, UUID operation, Authorization request, Deadline deadline) {
        var observed = store.read(orderId);
        validate(observed, request);
        if (observed.accepted() == null) {
            if (!retryable(observed)) throw new PaymentFailure(PAYMENT_RETRY_NOT_ALLOWED);
            try {
                var attempts = provider.listOrderPayments(observed.providerOrderId(), deadline);
                if (!observed.onlyFailures(attempts)) {
                    throw new PaymentFailure(PAYMENT_RETRY_NOT_ALLOWED);
                }
            } catch (PaymentProvider.EvidenceUnavailable failure) {
                throw new PaymentFailure(SERVICE_UNAVAILABLE);
            }
        }
        var current = store.recordRetry(orderId, operation, locked -> {
            validate(locked, request);
            deadline.remaining();
            if (locked.accepted() == null && (!retryable(locked) || locked.revision() != observed.revision())) {
                throw new PaymentFailure(PAYMENT_RETRY_NOT_ALLOWED);
            }
        });
        boolean resume = current.accepted() == null;
        return new Retry(current.paymentOrderId(), orderId, resume ? "CHECKOUT_READY" : "SUCCESSFUL",
                current.revision() + (resume ? 1 : 0), resume ? current.checkout(key) : null, current.accepted());
    }

    private void validate(PaymentState state, Authorization request) {
        if (request.lastAppliedPaymentRevision() == null || request.lastAppliedPaymentRevision() < 0
                || request.contributorId() == null || request.expiresAt() == null || request.pricing() == null) {
            throw new PaymentFailure(INVALID_REQUEST);
        }
        if (!state.contributorId().equals(request.contributorId()) || !state.pricing().equals(request.pricing())
                || !state.expiresAt().equals(request.expiresAt()) || request.lastAppliedPaymentRevision() > state.revision()
                || (state.accepted() == null && request.lastAppliedPaymentRevision() != state.revision())) {
            throw new PaymentFailure(PAYMENT_SNAPSHOT_MISMATCH);
        }
        if (state.accepted() == null && !clock.instant().isBefore(state.expiresAt())) {
            throw new PaymentFailure(PAYMENT_ORDER_EXPIRED);
        }
    }
}
