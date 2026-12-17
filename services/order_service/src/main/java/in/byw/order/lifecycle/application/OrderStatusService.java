package in.byw.order.lifecycle.application;

import in.byw.order.application.Deadline;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderGateway;
import in.byw.order.creation.application.OrderGateway.Checkout;
import in.byw.order.creation.domain.CreateOrderRequest.Pricing;
import in.byw.order.lifecycle.domain.Aggregate;
import in.byw.order.lifecycle.domain.Order;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

public class OrderStatusService {
    public record Receipt(UUID referenceId, String appreciationName, long appreciationAmountInPaise,
                          long estimatedGatewayFeeInPaise, long estimatedGatewayTaxInPaise,
                          long totalPaidInPaise, String currency, Instant paidAt) {}
    public record Status(UUID orderId, String status, Order.Appreciation appreciation, Pricing pricing,
                         String paymentStatus, boolean retryAllowed, Checkout checkout, Receipt receipt,
                         Instant createdAt, Instant expiresAt, Instant completedAt, boolean paymentDeadlineReached) {}

    private final LifecycleStore store;
    private final PaymentGateway payments;
    private final OrderGateway contributors;
    private final Clock clock;
    private final LifecycleLog log;

    public OrderStatusService(LifecycleStore store, PaymentGateway payments, OrderGateway contributors,
                              Clock clock, LifecycleLog log) {
        this.store = store;
        this.payments = payments;
        this.contributors = contributors;
        this.clock = clock;
        this.log = log;
    }

    public Status fetch(UUID orderId, String requestId, Deadline deadline) {
        log.record("status", "readSnapshot");
        Order initial = store.read(orderId);
        if (initial.paid()) return view(initial, "SUCCESSFUL", false, null);
        Aggregate remote;
        boolean eligible = false;
        try {
            remote = payments.fetch(orderId, requestId, deadline);
            if (!remote.matches(initial)) throw OrderProblem.invalidPayment();
            if (remote.paymentRevision() >= initial.revision() && !initial.expired(clock.instant())
                    && (remote.checkout() != null || remote.retryAllowed())) {
                eligible = eligible(initial, requestId, deadline);
            }
        } catch (CreationFailure failure) {
            if (failure.reason() == CreationFailure.Reason.INVALID_RESPONSE) throw failure;
            log.record("status", "unknown");
            return view(store.read(orderId), "UNKNOWN", false, null);
        }
        log.record("status", "revalidate");
        Order order = store.read(orderId);
        if (order.paid()) return view(order, "SUCCESSFUL", false, null);
        if (!remote.matches(order)) throw OrderProblem.invalidPayment();
        if (remote.paymentRevision() < order.revision()) return view(order, "UNKNOWN", false, null);
        if (remote.paymentRevision() == order.revision() && order.pending() && remote.retryableState()) {
            throw OrderProblem.invalidPayment();
        }
        if (!order.processing() && order.created() && remote.paymentRevision() == order.revision()
                && "CHECKOUT_READY".equals(remote.paymentStatus())) throw OrderProblem.invalidPayment();
        boolean safe = eligible && order.paymentOrderId() != null && !order.processing();
        return view(order, remote.paymentStatus(), safe && order.created() && remote.retryAllowed(),
                safe && order.pending() ? remote.checkout() : null);
    }

    boolean eligible(Order order, String requestId, Deadline deadline) {
        log.record("eligibility", "checkOriginalAccount");
        if (order.paymentAccountId() == null) return false;
        try {
            var result = contributors.eligibilityById(order.contributorId(), requestId, deadline);
            return result.eligible() && order.contributorId().equals(result.contributorId())
                    && order.paymentAccountId().equals(result.paymentAccountId());
        } catch (CreationFailure failure) {
            if (failure.reason() == CreationFailure.Reason.CONTRIBUTOR_NOT_FOUND) return false;
            throw failure;
        }
    }

    private Status view(Order order, String paymentStatus, boolean retry, Checkout checkout) {
        boolean expired = order.expired(clock.instant());
        var pricing = order.amounts().publicPrice();
        Receipt receipt = null;
        if (order.paid()) {
            log.record("status", "localReceipt");
            paymentStatus = "SUCCESSFUL";
            receipt = new Receipt(order.id(), order.appreciation().name(), pricing.priceInPaise(),
                    pricing.estimatedGatewayFeeInPaise(), pricing.estimatedGatewayTaxInPaise(),
                    pricing.totalPayableInPaise(), pricing.currency(), order.completedAt());
        }
        return new Status(order.id(), order.status(), order.appreciation(), pricing, paymentStatus,
                !expired && retry, expired ? null : checkout, receipt, order.createdAt(), order.expiresAt(),
                order.completedAt(), expired);
    }
}
