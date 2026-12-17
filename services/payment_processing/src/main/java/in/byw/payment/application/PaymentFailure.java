package in.byw.payment.application;

public final class PaymentFailure extends RuntimeException {
    public enum Reason {
        INVALID_REQUEST, NOT_FOUND, CONFLICT, SERVICE_UNAVAILABLE, DEADLINE_EXCEEDED, INTERNAL_ERROR,
        PAYMENT_ORDER_NOT_FOUND, PAYMENT_RETRY_OPERATION_NOT_FOUND, PAYMENT_RETRY_NOT_ALLOWED,
        PAYMENT_RETRY_IN_PROGRESS, PAYMENT_ORDER_EXPIRED, PAYMENT_SNAPSHOT_MISMATCH
    }

    private final Reason reason;

    public PaymentFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() { return reason; }
}
