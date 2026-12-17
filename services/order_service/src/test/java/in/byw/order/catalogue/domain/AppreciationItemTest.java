package in.byw.order.catalogue.domain;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AppreciationItemTest {
    private final UUID id = UUID.randomUUID();

    @Test
    void rejectsInvalidCatalogueData() {
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, "Tea", "🍵", 0));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, "Tea", "🍵", 101));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, " ", "🍵", 100));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, "a".repeat(26), "🍵", 100));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(new UUID(0, 0), "Tea", "🍵", 100));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, "Tea", "🍵🍵", 100));
        assertThrows(IllegalStateException.class, () -> new AppreciationItem(id, "Tea", "1", 100));
    }

    @Test
    void acceptsOneMultiCodePointEmoji() {
        new AppreciationItem(id, "Coffee", "☕️", 100);
    }
}
