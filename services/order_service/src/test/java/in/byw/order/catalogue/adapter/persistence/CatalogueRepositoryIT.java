package in.byw.order.catalogue.adapter.persistence;

import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogueRepositoryIT {
    @Test
    void listsActiveItemsInPriceOrderAndHidesUnavailableItems() throws Exception {
        assertEquals("disposable-ci", System.getenv("ORDER_TEST_CLUSTER"));
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(
                System.getenv("ORDER_TEST_JDBC_URL"), "order_runtime", System.getenv("ORDER_TEST_PASSWORD")));
        var repository = new CatalogueRepository(database);
        var expected = new ArrayList<UUID>();
        var hidden = new ArrayList<UUID>();
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT id, is_active, deleted_at FROM appreciation_items ORDER BY price_in_paise, name, id
                     """);
             var rows = statement.executeQuery()) {
            while (rows.next()) {
                UUID id = rows.getObject("id", UUID.class);
                if (rows.getBoolean("is_active") && rows.getTimestamp("deleted_at") == null) expected.add(id);
                else hidden.add(id);
            }
        }
        var items = repository.activeItems();
        assertTrue(items.size() >= 2);
        assertEquals(expected, items.stream().map(item -> item.id()).toList());
        for (var item : items) assertEquals(item, repository.findActive(item.id()).orElseThrow());
        for (UUID id : hidden) assertTrue(repository.findActive(id).isEmpty());
        assertTrue(repository.findActive(UUID.randomUUID()).isEmpty());
    }
}
