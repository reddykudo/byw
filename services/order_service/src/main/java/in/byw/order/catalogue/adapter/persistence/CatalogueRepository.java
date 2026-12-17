package in.byw.order.catalogue.adapter.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

import org.springframework.context.annotation.Profile;
import in.byw.order.catalogue.application.CatalogueItems;
import in.byw.order.catalogue.application.CatalogueFailure;
import in.byw.order.catalogue.application.CatalogueService;
import in.byw.order.catalogue.domain.AppreciationItem;

import org.springframework.stereotype.Repository;


@Repository
@Profile("sandbox")
public class CatalogueRepository implements CatalogueItems {
    private static final Logger logger = LoggerFactory.getLogger(CatalogueRepository.class);
    private static final String ACTIVE_ITEMS = """
            SELECT id, name, icon, price_in_paise
              FROM appreciation_items
             WHERE is_active AND deleted_at IS NULL
            """;
    private final DataSource database;

    public CatalogueRepository(DataSource database) {
        this.database = database;
    }

    @Override
    public List<AppreciationItem> activeItems() {
        return query(ACTIVE_ITEMS + " ORDER BY price_in_paise, name, id", null);
    }

    @Override
    public Optional<AppreciationItem> findActive(UUID itemId) {
        return query(ACTIVE_ITEMS + " AND id = ?", itemId).stream().findFirst();
    }

    private List<AppreciationItem> query(String sql, UUID itemId) {
        String operation = itemId == null ? "activeItems" : "findActive";
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                .addKeyValue("step", "openConnection").log("order_step");
        List<AppreciationItem> items = new ArrayList<>();
        try (var connection = database.getConnection()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(java.sql.Connection.TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(sql)) {
                if (itemId != null) statement.setObject(1, itemId);
                // One extra row lets the service detect a catalogue over the limit.
                statement.setMaxRows(CatalogueService.MAX_ACTIVE_ITEMS + 1);
                logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                        .addKeyValue("step", "executeSelect").log("order_step");
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) {
                        logger.atDebug().addKeyValue("layer", "domain").addKeyValue("operation", operation)
                                .addKeyValue("step", "validateItem").addKeyValue("row", rows.getRow()).log("order_step");
                        items.add(readItem(rows));
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                    .addKeyValue("step", "readFailed").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            throw new CatalogueFailure.Unavailable();
        }
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                .addKeyValue("step", "readComplete").addKeyValue("itemCount", items.size()).log("order_step");
        return items;
    }

    private AppreciationItem readItem(ResultSet rows) throws SQLException {
        return new AppreciationItem(rows.getObject("id", UUID.class), rows.getString("name"),
                rows.getString("icon"), rows.getLong("price_in_paise"));
    }
}
