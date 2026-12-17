package in.byw.order.catalogue.application;

import in.byw.order.catalogue.domain.AppreciationItem;
import java.util.List;
import static in.byw.order.catalogue.application.CatalogueEvents.Step;

public class CatalogueService {
    public static final int MAX_ACTIVE_ITEMS = 20;

    private final CatalogueItems items;
    private final CatalogueEvents events;

    public CatalogueService(CatalogueItems items, CatalogueEvents events) {
        this.items = items;
        this.events = events;
    }

    public record Catalogue(List<AppreciationItem> items, String currency) {}

    public Catalogue catalogue() {
        events.record(Step.READ_ACTIVE_ITEMS);
        List<AppreciationItem> activeItems = items.activeItems();
        events.record(Step.CHECK_ITEM_LIMIT);
        if (activeItems.size() > MAX_ACTIVE_ITEMS) {
            events.record(Step.LIMIT_EXCEEDED);
            throw new IllegalStateException("Active catalogue exceeds limit");
        }
        Catalogue result = new Catalogue(List.copyOf(activeItems), "INR");
        events.record(Step.CATALOGUE_READY);
        return result;
    }
}
