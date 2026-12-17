package in.byw.order.history.adapter.persistence;

import in.byw.order.history.application.HistoryReader;
import in.byw.order.history.domain.HistoryPosition;
import in.byw.order.history.domain.SuccessfulOrder;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
public class HistoryRepository implements HistoryReader {
    private static final Logger logger = LoggerFactory.getLogger(HistoryRepository.class);
    private static final String SELECT = """
            SELECT o.id, o.contributor_id, o.item_name_snapshot, o.item_price_in_paise, o.status, o.currency,
                   o.successful_payment_id, o.created_at, o.completed_at, coalesce(d.sharing_consent, false) AS consent,
                   CASE WHEN d.sharing_consent THEN d.name_encrypted END AS name_encrypted,
                   CASE WHEN d.sharing_consent THEN d.phone_encrypted END AS phone_encrypted,
                   CASE WHEN d.sharing_consent THEN d.message_encrypted END AS message_encrypted
            FROM orders o LEFT JOIN order_appreciator_details d ON d.order_id = o.id
            WHERE o.contributor_id = ? AND o.status = 'SUCCESSFUL'
            """;
    private final DataSource database;
    private final MeterRegistry metrics;

    public HistoryRepository(DataSource database, MeterRegistry metrics) {
        this.database = database;
        this.metrics = metrics;
    }

    @Override
    public List<SuccessfulOrder> list(UUID contributorId, HistoryPosition before, int maxRows) {
        return read(contributorId, null, before, maxRows);
    }

    @Override
    public Optional<SuccessfulOrder> detail(UUID contributorId, UUID orderId) {
        var rows = read(contributorId, orderId, null, 0);
        if (rows.size() > 1) throw new IllegalStateException("Duplicate history detail");
        return rows.stream().findFirst();
    }

    private List<SuccessfulOrder> read(UUID contributorId, UUID orderId, HistoryPosition before, int maxRows) {
        String operation = orderId == null ? "list" : "detail";
        String boundary = before == null ? "" : " AND (o.completed_at, o.id) < (?, ?)";
        String sql = SELECT + (orderId == null ? boundary + " ORDER BY o.completed_at DESC, o.id DESC LIMIT ?"
                : " AND o.id = ?");
        Timer.Sample timer = Timer.start(metrics);
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                .addKeyValue("step", "readHistory").log("order_step");
        List<SuccessfulOrder> results = new ArrayList<>();
        try (var connection = database.getConnection()) {
            connection.setReadOnly(true);
            connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try (var statement = connection.prepareStatement(sql)) {
                statement.setObject(1, contributorId);
                if (orderId != null) {
                    statement.setObject(2, orderId);
                } else if (before == null) {
                    statement.setInt(2, maxRows);
                } else {
                    statement.setTimestamp(2, Timestamp.from(before.completedAt()));
                    statement.setObject(3, before.orderId());
                    statement.setInt(4, maxRows);
                }
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) results.add(map(rows));
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                    .addKeyValue("step", "readFailed").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            metrics.counter("order.history.db.errors", "operation", operation).increment();
            throw new Unavailable();
        } finally {
            timer.stop(metrics.timer("order.history.db", "operation", operation));
        }
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                .addKeyValue("step", "readComplete").addKeyValue("rows", results.size()).log("order_step");
        return results;
    }

    private SuccessfulOrder map(ResultSet rows) throws SQLException {
        return new SuccessfulOrder(rows.getObject("id", UUID.class), rows.getObject("contributor_id", UUID.class),
                rows.getString("item_name_snapshot"), rows.getLong("item_price_in_paise"),
                rows.getString("status"), rows.getString("currency"), rows.getObject("successful_payment_id", UUID.class),
                rows.getTimestamp("created_at").toInstant(), rows.getTimestamp("completed_at").toInstant(),
                rows.getBoolean("consent"), rows.getBytes("name_encrypted"), rows.getBytes("phone_encrypted"),
                rows.getBytes("message_encrypted"));
    }
}
