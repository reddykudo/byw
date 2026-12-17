package in.byw.order.lifecycle.application;

import in.byw.order.application.Deadline;
import in.byw.order.creation.application.OrderGateway.Checkout;
import in.byw.order.lifecycle.domain.Aggregate;
import in.byw.order.lifecycle.domain.Order;
import java.util.UUID;

public interface PaymentGateway {
    record Retry(UUID paymentOrderId, UUID orderId, String paymentStatus, long paymentRevision,
                 Checkout checkout, Aggregate.Capture acceptedPayment) {}
    record Operation(UUID retryOperationId, UUID orderId, UUID paymentOrderId, String operationStatus) {}

    Aggregate fetch(UUID orderId, String requestId, Deadline deadline);
    Retry authorize(Order order, UUID reservationId, String requestId, Deadline deadline);
    Operation operation(UUID reservationId, String requestId, Deadline deadline);
}
