package in.byw.order.lifecycle.application;

import in.byw.order.application.Deadline;
import in.byw.order.lifecycle.domain.Order;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import static in.byw.order.lifecycle.application.OrderProblem.*;

public class RecoveryService {
    private final LifecycleStore store;
    private final PaymentGateway payments;
    private final RetryService retries;
    private final Clock clock;
    private final LifecycleLog log;

    public RecoveryService(LifecycleStore store, PaymentGateway payments, RetryService retries,
                           Clock clock, LifecycleLog log) {
        this.store = store;
        this.payments = payments;
        this.retries = retries;
        this.clock = clock;
        this.log = log;
    }

    public void recover(LifecycleStore.Reservation reservation, String requestId, Deadline deadline) {
        long minutes = Duration.between(reservation.createdAt(), clock.instant()).toMinutes();
        if (minutes >= 1440) log.record("recovery", "critical");
        else if (minutes >= 60) log.record("recovery", "high");
        else if (minutes >= 15) log.record("recovery", "warning");
        if (reservation.orderId() == null) {
            // No external mutation can start before the reservation is bound.
            store.close(reservation, "FAILED");
            return;
        }
        Order order = store.read(reservation.orderId());
        if (reservation.retry()) {
            retries.recover(reservation, order, requestId, deadline);
            return;
        }
        if (order.paid()) {
            store.close(reservation, "COMPLETED");
            return;
        }
        log.record("recovery", "readAggregate");
        var remote = payments.fetch(order.id(), requestId, deadline);
        if (!remote.matches(order)) throw invalidPayment();
        if (remote.paymentRevision() < order.revision() || "PROCESSING".equals(remote.paymentStatus())
                || "UNKNOWN".equals(remote.paymentStatus())) return;
        store.commit(order.id(), reservation, "COMPLETED", null, requestId, locked -> {
            if (locked.paid()) return locked;
            if (!remote.matches(locked) || locked.version() != order.version()) throw conflict("PAYMENT_REVISION_CONFLICT");
            String status = locked.status();
            if (locked.created() && !remote.retryableState() && !locked.expired(clock.instant())) {
                status = "PAYMENT_PENDING";
            }
            if (locked.pending() && remote.retryableState()) throw conflict("PAYMENT_REVISION_CONFLICT");
            return locked.advance(remote.paymentOrderId(), remote.paymentRevision(), status, null, null);
        });
        log.record("recovery", "committed");
    }

    public void expire(UUID orderId, String requestId, Deadline deadline) {
        Order order = store.read(orderId);
        if (order.paid() || order.processing() || !order.expired(clock.instant())) return;
        var remote = payments.fetch(orderId, requestId, deadline);
        if (!remote.matches(order)) throw invalidPayment();
        if (remote.acceptedPayment() != null) {
            log.record("expiry", "awaitingCaptureEvent");
            return;
        }
        if (remote.paymentRevision() < order.revision() || (!remote.retryableState()
                && !"CHECKOUT_READY".equals(remote.paymentStatus()))) {
            log.record("expiry", "unresolved");
            return;
        }
        store.commit(orderId, null, null, null, requestId, locked -> {
            if (locked.processing() || locked.version() != order.version() || !locked.expired(clock.instant())
                    || !remote.matches(locked) || locked.paid()) return locked;
            return locked.advance(remote.paymentOrderId(), remote.paymentRevision(), "EXPIRED", null, null);
        });
        log.record("expiry", "checked");
    }
}
