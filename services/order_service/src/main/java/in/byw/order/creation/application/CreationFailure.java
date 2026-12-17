package in.byw.order.creation.application;

public final class CreationFailure extends RuntimeException {
    public enum Reason { CONTRIBUTOR_NOT_FOUND, NOT_FOUND, CONFLICT, INVALID_RESPONSE, UNAVAILABLE, TIMEOUT }
    private final Reason reason;

    public CreationFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
