package in.byw.payment.lifecycle;

import java.util.UUID;
import java.util.function.Consumer;

interface PaymentOrders {
    PaymentState read(UUID orderId);
    PaymentState.Operation operation(UUID operationId);

    // Recheck the observed state under lock before recording the operation.
    PaymentState recordRetry(UUID orderId, UUID operationId, Consumer<PaymentState> validateLocked);
}
