package in.byw.order.events.application;

import in.byw.order.application.Deadline;
import in.byw.order.events.domain.PaymentEvent;
import in.byw.order.lifecycle.application.*;
import in.byw.order.lifecycle.domain.Aggregate;
import in.byw.order.lifecycle.domain.Order;
import java.time.Clock;
import java.util.UUID;
import static in.byw.order.lifecycle.application.OrderProblem.*;

public class PaymentEventService {
    public record Acknowledgement(UUID eventId, UUID orderId, boolean duplicate) {}
    private static final class NeedsEvidence extends RuntimeException {}
    private final LifecycleStore store;
    private final PaymentGateway payments;
    private final Clock clock;
    private final LifecycleLog log;

    public PaymentEventService(LifecycleStore store, PaymentGateway payments, Clock clock, LifecycleLog log) {
        this.store = store;
        this.payments = payments;
        this.clock = clock;
        this.log = log;
    }

    public Acknowledgement process(PaymentEvent event, byte[] hash, String requestId, Deadline deadline) {
        var key = new LifecycleStore.EventKey(event.eventId(), event.eventType(), event.eventVersion(), hash);
        log.record("paymentEvent", "checkDuplicate");
        boolean duplicate = store.duplicate(event.orderId(), key);
        if (!duplicate) {
            try {
                duplicate = apply(event, key, requestId, null);
            } catch (NeedsEvidence missing) {
                // The first transaction rolled back, including its deduplication insert.
                log.record("paymentEvent", "recoverAssociationOrRevision");
                var aggregate = payments.fetch(event.orderId(), requestId, deadline);
                deadline.remaining();
                duplicate = apply(event, key, requestId, aggregate);
            }
        }
        log.record("paymentEvent", duplicate ? "duplicate" : "committed");
        return new Acknowledgement(event.eventId(), event.orderId(), duplicate);
    }

    private boolean apply(PaymentEvent event, LifecycleStore.EventKey key, String requestId, Aggregate evidence) {
        return store.commit(event.orderId(), null, null, key, requestId,
                order -> decide(order, event, evidence)).duplicate();
    }

    private Order decide(Order order, PaymentEvent event, Aggregate evidence) {
        if (!order.contributorId().equals(event.contributorId()) || (order.paymentOrderId() != null
                && !order.paymentOrderId().equals(event.paymentOrderId()))) {
            throw conflict("PAYMENT_ASSOCIATION_MISMATCH");
        }
        if (evidence != null) {
            if (!event.paymentOrderId().equals(evidence.paymentOrderId()) || !evidence.matches(order)) {
                throw conflict("PAYMENT_ASSOCIATION_MISMATCH");
            }
            if (evidence.paymentRevision() < Math.max(order.revision(), event.paymentRevision())) {
                throw conflict("PAYMENT_REVISION_CONFLICT");
            }
        } else if (order.paymentOrderId() == null) throw new NeedsEvidence();

        if (event.data() instanceof PaymentEvent.Success success) return capture(order, event, success, evidence);
        return failure(order, event, (PaymentEvent.Failure) event.data(), evidence);
    }

    private Order capture(Order order, PaymentEvent event, PaymentEvent.Success success, Aggregate evidence) {
        var amounts = new Order.Amounts(success.appreciationAmountInPaise(), success.commissionAmountInPaise(),
                success.contributorEntitlementInPaise(), success.estimatedGatewayFeeInPaise(),
                success.estimatedGatewayTaxInPaise(), success.totalPaidInPaise(), success.currency());
        if (!amounts.equals(order.amounts())) throw conflict("PAYMENT_SNAPSHOT_MISMATCH");
        if (success.capturedAt().isBefore(order.createdAt()) || success.capturedAt().isAfter(event.occurredAt())) {
            throw conflict("PAYMENT_EVENT_CONFLICT");
        }
        if (order.paid()) {
            if (!order.acceptedId().equals(success.paymentId())) throw conflict("PAYMENT_EVENT_CONFLICT");
            if (event.paymentRevision() <= order.revision()) return order;
        } else if (event.paymentRevision() <= order.revision() && evidence == null) {
            throw new NeedsEvidence();
        }
        if (evidence != null && (evidence.acceptedPayment() == null
                || !success.paymentId().equals(evidence.acceptedPayment().paymentId())
                || !success.capturedAt().equals(evidence.acceptedPayment().capturedAt()))) {
            throw conflict("PAYMENT_REVISION_CONFLICT");
        }
        if (order.expired(success.capturedAt())) log.record("paymentEvent", "lateCapture");
        long revision = evidence == null ? event.paymentRevision() : evidence.paymentRevision();
        return order.advance(event.paymentOrderId(), revision, "SUCCESSFUL", success.paymentId(),
                order.paid() ? order.completedAt() : clock.instant());
    }

    private Order failure(Order order, PaymentEvent event, PaymentEvent.Failure failure, Aggregate evidence) {
        if (event.paymentRevision() < order.revision()) {
            log.record("paymentEvent", "staleFailure");
            return order;
        }
        if (failure.failedAt().isBefore(order.createdAt()) || failure.failedAt().isAfter(event.occurredAt())) {
            throw conflict("PAYMENT_EVENT_CONFLICT");
        }
        boolean definitive = failure.definitiveFailure() && !failure.hasUnresolvedPayments()
                && !failure.hasAcceptedPayment();
        if (evidence == null && ((order.paid() != failure.hasAcceptedPayment())
                || (event.paymentRevision() == order.revision() && definitive && order.pending()))) {
            throw new NeedsEvidence();
        }
        if (evidence != null) {
            if (order.paid() && (evidence.acceptedPayment() == null
                    || !order.acceptedId().equals(evidence.acceptedPayment().paymentId()))) {
                throw conflict("PAYMENT_REVISION_CONFLICT");
            }
            if (evidence.paymentRevision() > event.paymentRevision()) {
                return order.paymentOrderId() != null ? order : order.advance(event.paymentOrderId(),
                        order.revision(), order.status(), order.acceptedId(), order.completedAt());
            }
            if ((evidence.acceptedPayment() != null) != failure.hasAcceptedPayment()
                    || definitive && !"FAILED".equals(evidence.paymentStatus())) {
                throw conflict("PAYMENT_REVISION_CONFLICT");
            }
        }
        String status = order.status();
        if (definitive && !order.paid() && !"EXPIRED".equals(status)) {
            status = order.expired(clock.instant()) ? "EXPIRED" : "CREATED";
        }
        return order.advance(event.paymentOrderId(), event.paymentRevision(), status, order.acceptedId(), order.completedAt());
    }
}
