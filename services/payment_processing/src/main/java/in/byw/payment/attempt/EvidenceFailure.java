package in.byw.payment.attempt;

public sealed class EvidenceFailure extends RuntimeException {
    private EvidenceFailure() {}
    public static final class MissingEventTime extends EvidenceFailure {}
    public static final class EvidenceConflict extends EvidenceFailure {}
}
