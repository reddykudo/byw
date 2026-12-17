package in.byw.order.catalogue.application;

public interface CatalogueEvents {
    enum Step {
        READ_ACTIVE_ITEMS, CHECK_ITEM_LIMIT, LIMIT_EXCEEDED, CATALOGUE_READY,
        LOAD_PREVIEW_ITEM, ITEM_UNAVAILABLE, REQUEST_FEE, VERIFY_ESTIMATE, ESTIMATE_REJECTED, PREVIEW_READY
    }

    void record(Step step);
}
