package in.byw.order.lifecycle.application;

import in.byw.order.application.Deadline;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderGateway.Checkout;
import in.byw.order.creation.domain.CreateOrderRequest.Pricing;
import in.byw.order.lifecycle.application.LifecycleStore.Reservation;
import in.byw.order.lifecycle.domain.Aggregate;
import in.byw.order.lifecycle.domain.Order;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import static in.byw.order.lifecycle.application.OrderProblem.*;

public class RetryService {
    public record Result(UUID orderId, String status, String paymentStatus, Order.Appreciation appreciation,
                         Pricing pricing, Checkout checkout, boolean paymentDeadlineReached,
                         Instant createdAt, Instant expiresAt, Instant completedAt) {}
    private final LifecycleStore store;
    private final PaymentGateway payments;
    private final OrderStatusService status;
    private final Clock clock;
    private final LifecycleLog log;

    public RetryService(LifecycleStore store, PaymentGateway payments, OrderStatusService status,
                        Clock clock, LifecycleLog log) {
        this.store = store;
        this.payments = payments;
        this.status = status;
        this.clock = clock;
        this.log = log;
    }

    public Result retry(UUID orderId, UUID key, String requestId, Deadline deadline) {
        log.record("retry", "reserve");
        Reservation reservation = store.reserve(key);
        if (reservation.orderId() != null) {
            if (!orderId.equals(reservation.orderId()) || !"PROCESSING".equals(reservation.status())) {
                throw conflict("IDEMPOTENCY_KEY_ALREADY_USED");
            }
            log.record("retry", "recoverSameKey");
            return recover(reservation, store.read(orderId), requestId, deadline);
        }
        Order order;
        Aggregate remote;
        try {
            order = store.read(orderId);
            validateEntry(order);
            log.record("retry", "checkAggregate");
            remote = payments.fetch(orderId, requestId, deadline);
            if (!remote.matches(order)) throw invalidPayment();
            if (remote.paymentRevision() < order.revision()) throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
            if (remote.acceptedPayment() == null) {
                if (remote.checkout() != null) throw conflict("CHECKOUT_ALREADY_AVAILABLE");
                if (!remote.retryAllowed()) throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
                requireAccount(order, requestId, deadline);
                deadline.remaining();
                log.record("retry", "lockAndAttach");
                store.attach(reservation, order);
            }
        } catch (RuntimeException failure) {
            // A version change protects against releasing an ambiguously committed attachment.
            store.close(reservation, "FAILED");
            throw failure;
        }
        if (remote.acceptedPayment() != null) {
            store.close(reservation, "FAILED");
            return result(order, "SUCCESSFUL", null);
        }
        return authorize(reservation, order, remote.paymentRevision(), requestId, deadline);
    }

    private void validateEntry(Order order) {
        if (order.paid()) throw conflict("ORDER_ALREADY_SUCCESSFUL");
        if (order.expired(clock.instant())) throw conflict("ORDER_EXPIRED");
        if (order.pending()) throw conflict("CHECKOUT_ALREADY_AVAILABLE");
        if (order.processing()) throw conflict("PAYMENT_RETRY_IN_PROGRESS");
        if (!order.created() || order.paymentOrderId() == null) throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
    }

    private Result authorize(Reservation reservation, Order order, long observedRevision,
                             String requestId, Deadline deadline) {
        var attached = new Reservation(reservation.id(), order.id(), "RETRY_PAYMENT", "PROCESSING",
                reservation.version() + 1, reservation.createdAt());
        log.record("retry", "authorizeOnce");
        PaymentGateway.Retry reply;
        try {
            reply = payments.authorize(order, reservation.id(), requestId, deadline);
        } catch (OrderProblem failure) {
            if (failure.status == 409) store.close(attached, "FAILED");
            throw failure;
        } catch (CreationFailure failure) {
            log.record("retry", "uncertain");
            throw failure;
        }
        if (!order.id().equals(reply.orderId()) || !order.paymentOrderId().equals(reply.paymentOrderId())
                || reply.paymentRevision() < observedRevision) throw invalidPayment();
        if ("PROCESSING".equals(reply.paymentStatus())) return result(store.read(order.id()), "PROCESSING", null);
        if ("SUCCESSFUL".equals(reply.paymentStatus())) {
            var aggregate = new Aggregate(order.id(), reply.paymentOrderId(), order.contributorId(), "SUCCESSFUL",
                    reply.paymentRevision(), false, null, reply.acceptedPayment(), order.amounts(), order.expiresAt());
            if (!aggregate.matches(order)) throw invalidPayment();
            store.close(attached, "COMPLETED");
            return result(store.read(order.id()), "SUCCESSFUL", null);
        }
        if (reply.paymentRevision() <= observedRevision || !"CHECKOUT_READY".equals(reply.paymentStatus()) || reply.acceptedPayment() != null
                || !Aggregate.validCheckout(reply.checkout(), order.amounts().totalPayableInPaise())) throw invalidPayment();
        return finish(attached, order, reply.paymentRevision(), reply.checkout(), requestId);
    }

    private void requireAccount(Order order, String requestId, Deadline deadline) {
        if (!status.eligible(order, requestId, deadline)) throw conflict("CONTRIBUTOR_NOT_AVAILABLE");
    }

    Result recover(Reservation reservation, Order order, String requestId, Deadline deadline) {
        log.record("retry", "readExactOperation");
        var operation = payments.operation(reservation.id(), requestId, deadline);
        if (!reservation.id().equals(operation.retryOperationId()) || !order.id().equals(operation.orderId())
                || !order.paymentOrderId().equals(operation.paymentOrderId())) throw invalidPayment();
        var remote = payments.fetch(order.id(), requestId, deadline);
        if (!remote.matches(order) || remote.paymentRevision() < order.revision()) throw invalidPayment();
        if ("PROCESSING".equals(operation.operationStatus())) return result(order, "PROCESSING", null);
        if ("FAILED".equals(operation.operationStatus())) {
            store.close(reservation, "FAILED");
            throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
        }
        if (!"COMPLETED".equals(operation.operationStatus())) throw invalidPayment();
        if (remote.acceptedPayment() != null || order.paid()) {
            store.close(reservation, "COMPLETED");
            return result(order, "SUCCESSFUL", null);
        }
        if (remote.retryableState()) {
            store.close(reservation, "COMPLETED");
            throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
        }
        if (order.expired(clock.instant())) {
            store.close(reservation, "COMPLETED");
            throw conflict("ORDER_EXPIRED");
        }
        if (remote.checkout() == null) return result(order, "PROCESSING", null);
        boolean eligible = status.eligible(order, requestId, deadline);
        Result recovered = finish(reservation, order, remote.paymentRevision(), remote.checkout(), requestId);
        if (!eligible && !"SUCCESSFUL".equals(recovered.paymentStatus())) throw conflict("CONTRIBUTOR_NOT_AVAILABLE");
        return recovered;
    }

    private Result finish(Reservation reservation, Order order, long revision, Checkout checkout, String requestId) {
        log.record("retry", "finalize");
        Order current = store.commit(order.id(), reservation, "COMPLETED", null, requestId, locked -> {
            if (locked.paid() || locked.expired(clock.instant())) return locked;
            if (!locked.created() || locked.version() != order.version() || revision <= locked.revision()) {
                throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
            }
            return locked.advance(locked.paymentOrderId(), revision, "PAYMENT_PENDING", null, null);
        }).order();
        if (!current.paid() && current.expired(clock.instant())) throw conflict("ORDER_EXPIRED");
        return result(current, "CHECKOUT_READY", checkout);
    }

    private Result result(Order order, String state, Checkout checkout) {
        boolean expired = order.expired(clock.instant());
        return new Result(order.id(), order.status(), order.paid() ? "SUCCESSFUL" : state, order.appreciation(),
                order.amounts().publicPrice(), expired || order.paid() ? null : checkout, expired,
                order.createdAt(), order.expiresAt(), order.completedAt());
    }
}
