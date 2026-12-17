package in.byw.order.catalogue.application;

public abstract class CatalogueFailure extends RuntimeException {
    private CatalogueFailure() {}

    public static final class ItemUnavailable extends CatalogueFailure {}
    public static final class InvalidEstimate extends CatalogueFailure {}
    public static final class Unavailable extends CatalogueFailure {}
    public static final class Timeout extends CatalogueFailure {}
}
