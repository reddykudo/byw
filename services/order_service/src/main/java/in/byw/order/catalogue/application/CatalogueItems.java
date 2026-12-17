package in.byw.order.catalogue.application;

import in.byw.order.catalogue.domain.AppreciationItem;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CatalogueItems {
    List<AppreciationItem> activeItems();
    Optional<AppreciationItem> findActive(UUID itemId);
}
