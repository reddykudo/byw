package in.byw.contributor.application;

public abstract class ContributorFailure extends RuntimeException {
    private ContributorFailure() {}

    public static final class DeadlineExceeded extends ContributorFailure {}
    public static final class InvalidInput extends ContributorFailure {}
    public static final class Unauthenticated extends ContributorFailure {}
    public static final class Unavailable extends ContributorFailure {}
    public static final class Conflict extends ContributorFailure {}
    public static final class NotFound extends ContributorFailure {}
}
