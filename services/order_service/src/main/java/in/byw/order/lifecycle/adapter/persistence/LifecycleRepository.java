package in.byw.order.lifecycle.adapter.persistence;

import in.byw.order.lifecycle.application.LifecycleStore;
import in.byw.order.lifecycle.application.OrderProblem;
import in.byw.order.lifecycle.domain.Order;
import java.security.MessageDigest;
import java.sql.*;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import static in.byw.order.lifecycle.application.OrderProblem.*;

@Repository
@Profile("sandbox & razorpay-test")
public class LifecycleRepository implements LifecycleStore {
    private static final org.slf4j.Logger logger = LoggerFactory.getLogger(LifecycleRepository.class);
    private final DataSource database;
    private final Clock clock;

    public LifecycleRepository(DataSource database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }

    private interface Work<T> { T run(Connection connection) throws SQLException; }

    private <T> T transaction(String operation, Work<T> work) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation).log("begin");
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try (var statement = connection.createStatement()) {
                statement.execute("SET LOCAL statement_timeout='3s'");
                statement.execute("SET LOCAL lock_timeout='2s'");
                T result = work.run(connection);
                connection.commit();
                logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation).log("commit");
                return result;
            } catch (RuntimeException | SQLException failure) {
                connection.rollback();
                logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", operation).log("rollback");
                throw failure;
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", operation)
                    .addKeyValue("sqlState", failure.getSQLState()).log("database_failure");
            if ("23505".equals(failure.getSQLState()) && "attachRetry".equals(operation)) {
                throw conflict("PAYMENT_RETRY_IN_PROGRESS");
            }
            throw unavailable();
        }
    }

    @Override
    public Order read(UUID orderId) {
        return transaction("readOrder", connection -> read(connection, orderId, false));
    }

    private Order read(Connection connection, UUID orderId, boolean lock) throws SQLException {
        String sql = """
                SELECT id, contributor_id, payment_account_id, payment_order_id, successful_payment_id,
                    last_applied_payment_revision, status, appreciation_item_id, item_name_snapshot,
                    item_price_in_paise, commission_amount_in_paise, contributor_entitlement_in_paise,
                    estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise, total_payable_in_paise,
                    currency, created_at, expires_at, completed_at, version,
                    EXISTS (SELECT 1 FROM idempotency_keys k WHERE k.order_id = orders.id
                            AND k.status = 'PROCESSING') AS processing
                FROM orders WHERE id = ?
                """ + (lock ? " FOR UPDATE" : "");
        try (var query = connection.prepareStatement(sql)) {
            query.setObject(1, orderId);
            try (var row = query.executeQuery()) {
                if (!row.next()) throw new OrderProblem(404, "ORDER_NOT_FOUND");
                var amounts = new Order.Amounts(row.getLong("item_price_in_paise"), row.getLong("commission_amount_in_paise"),
                        row.getLong("contributor_entitlement_in_paise"), row.getLong("estimated_gateway_fee_in_paise"),
                        row.getLong("estimated_gateway_tax_in_paise"), row.getLong("total_payable_in_paise"), row.getString("currency"));
                var item = new Order.Appreciation(row.getObject("appreciation_item_id", UUID.class), row.getString("item_name_snapshot"));
                var completed = row.getTimestamp("completed_at");
                return new Order(orderId, row.getObject("contributor_id", UUID.class),
                        row.getObject("payment_account_id", UUID.class), row.getObject("payment_order_id", UUID.class),
                        row.getObject("successful_payment_id", UUID.class), row.getLong("last_applied_payment_revision"),
                        row.getString("status"), item, amounts, row.getTimestamp("created_at").toInstant(),
                        row.getTimestamp("expires_at").toInstant(), completed == null ? null : completed.toInstant(),
                        row.getLong("version"), row.getBoolean("processing"));
            }
        }
    }

    @Override
    public Reservation reserve(UUID key) {
        return transaction("reserveRetry", connection -> {
            UUID id = UUID.randomUUID();
            try (var insert = connection.prepareStatement("""
                    INSERT INTO idempotency_keys (id, idempotency_key, operation) VALUES (?, ?, 'RETRY_PAYMENT')
                    ON CONFLICT (operation, idempotency_key) DO NOTHING
                    """)) {
                insert.setObject(1, id);
                insert.setObject(2, key);
                insert.executeUpdate();
            }
            try (var query = connection.prepareStatement("""
                    SELECT id, order_id, operation, status, version, created_at FROM idempotency_keys
                    WHERE operation = 'RETRY_PAYMENT' AND idempotency_key = ?
                    """)) {
                query.setObject(1, key);
                try (var rows = query.executeQuery()) {
                    if (!rows.next()) throw unavailable();
                    var saved = reservation(rows);
                    if (!id.equals(saved.id()) && saved.orderId() == null) throw conflict("IDEMPOTENCY_KEY_ALREADY_USED");
                    return saved;
                }
            }
        });
    }

    private Reservation reservation(ResultSet row) throws SQLException {
        return new Reservation(row.getObject("id", UUID.class), row.getObject("order_id", UUID.class),
                row.getString("operation"), row.getString("status"), row.getLong("version"),
                row.getTimestamp("created_at").toInstant());
    }

    private void lock(Connection connection, Reservation expected) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT id, order_id, operation, status, version, created_at FROM idempotency_keys
                WHERE id = ? AND version = ? AND status = 'PROCESSING' FOR UPDATE
                """)) {
            query.setObject(1, expected.id());
            query.setLong(2, expected.version());
            try (var row = query.executeQuery()) {
                if (!row.next() || !Objects.equals(row.getObject("order_id", UUID.class), expected.orderId())) {
                    throw conflict("IDEMPOTENCY_KEY_ALREADY_USED");
                }
            }
        }
    }

    @Override
    public void attach(Reservation reservation, Order expected) {
        transaction("attachRetry", connection -> {
            lock(connection, reservation);
            Order current = read(connection, expected.id(), true);
            if (current.paid()) throw conflict("ORDER_ALREADY_SUCCESSFUL");
            if (current.expired(clock.instant())) throw conflict("ORDER_EXPIRED");
            if (!current.created() || current.version() != expected.version()) throw conflict("PAYMENT_RETRY_NOT_ALLOWED");
            // The order lock serializes competing keys without locking a second reservation.
            try (var query = connection.prepareStatement("""
                    SELECT 1 FROM idempotency_keys WHERE order_id = ? AND status = 'PROCESSING'
                    """)) {
                query.setObject(1, current.id());
                try (var rows = query.executeQuery()) {
                    if (rows.next()) throw conflict("PAYMENT_RETRY_IN_PROGRESS");
                }
            }
            updateReservation(connection, reservation, current.id(), "PROCESSING");
            return null;
        });
    }

    @Override
    public void close(Reservation reservation, String status) {
        transaction("closeReservation", connection -> {
            lock(connection, reservation);
            updateReservation(connection, reservation, reservation.orderId(), status);
            return null;
        });
    }

    private void updateReservation(Connection connection, Reservation reservation, UUID orderId, String status)
            throws SQLException {
        try (var update = connection.prepareStatement("""
                UPDATE idempotency_keys SET order_id = ?, status = ?, version = version + 1,
                    updated_at = clock_timestamp() WHERE id = ? AND version = ? AND status = 'PROCESSING'
                """)) {
            update.setObject(1, orderId);
            update.setString(2, status);
            update.setObject(3, reservation.id());
            update.setLong(4, reservation.version());
            if (update.executeUpdate() != 1) throw conflict("IDEMPOTENCY_KEY_ALREADY_USED");
        }
    }

    @Override
    public boolean duplicate(UUID orderId, EventKey event) {
        return transaction("checkEvent", connection -> duplicate(connection, orderId, event));
    }

    private boolean duplicate(Connection connection, UUID orderId, EventKey event) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT event_type, order_id, event_version, payload_hash FROM processed_events WHERE event_id = ?
                """)) {
            query.setObject(1, event.id());
            try (var row = query.executeQuery()) {
                if (!row.next()) return false;
                if (!event.type().equals(row.getString(1)) || !orderId.equals(row.getObject(2, UUID.class))
                        || event.version() != row.getInt(3) || !MessageDigest.isEqual(event.hash(), row.getBytes(4))) {
                    throw conflict("PAYMENT_EVENT_CONFLICT");
                }
                return true;
            }
        }
    }

    private boolean insertEvent(Connection connection, UUID orderId, EventKey event) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO processed_events(event_id, event_type, order_id, event_version, payload_hash)
                VALUES (?, ?, ?, ?, ?) ON CONFLICT (event_id) DO NOTHING
                """)) {
            insert.setObject(1, event.id());
            insert.setString(2, event.type());
            insert.setObject(3, orderId);
            insert.setInt(4, event.version());
            insert.setBytes(5, event.hash());
            if (insert.executeUpdate() == 1) return true;
        }
        if (!duplicate(connection, orderId, event)) throw unavailable();
        return false;
    }

    @Override
    public Commit commit(UUID orderId, Reservation reservation, String outcome, EventKey event,
                         String requestId, UnaryOperator<Order> decision) {
        return transaction(event == null ? "updateOrder" : "applyEvent", connection -> {
            if (reservation != null) {
                if (!orderId.equals(reservation.orderId())) throw conflict("PAYMENT_ASSOCIATION_MISMATCH");
                lock(connection, reservation);
            }
            Order current = read(connection, orderId, true);
            if (event != null && !insertEvent(connection, orderId, event)) return new Commit(current, true);
            Order next = decision.apply(current);
            if (next != current) {
                save(connection, next, requestId, event);
                if (next.paid() && !current.paid()) queueNotification(connection, orderId);
            }
            if (reservation != null) updateReservation(connection, reservation, orderId, outcome);
            return new Commit(next, false);
        });
    }

    private void save(Connection connection, Order order, String requestId, EventKey event) throws SQLException {
        try (var context = connection.prepareStatement("""
                SELECT set_config('app.actor_type', 'SYSTEM', true), set_config('app.actor_id', ?, true),
                       set_config('app.request_id', ?, true), set_config('app.reason', ?, true)
                """)) {
            context.setString(1, event == null ? "Order" : "Payment");
            context.setString(2, requestId);
            context.setString(3, event == null ? "Order lifecycle" : event.type());
            context.execute();
        }
        try (var update = connection.prepareStatement("""
                UPDATE orders SET payment_order_id = ?, last_applied_payment_revision = ?, status = ?,
                    successful_payment_id = ?, completed_at = ?, updated_at = clock_timestamp(), version = version + 1
                WHERE id = ? AND version = ?
                """)) {
            update.setObject(1, order.paymentOrderId());
            update.setLong(2, order.revision());
            update.setString(3, order.status());
            update.setObject(4, order.acceptedId());
            update.setTimestamp(5, order.completedAt() == null ? null : Timestamp.from(order.completedAt()));
            update.setObject(6, order.id());
            update.setLong(7, order.version() - 1);
            try {
                if (update.executeUpdate() != 1) throw unavailable();
            } catch (SQLException failure) {
                if ("23505".equals(failure.getSQLState())) throw conflict("PAYMENT_ASSOCIATION_MISMATCH");
                throw failure;
            }
        }
    }

    private void queueNotification(Connection connection, UUID orderId) throws SQLException {
        try (var insert = connection.prepareStatement("""
                INSERT INTO whatsapp_notification_jobs (id, order_id)
                SELECT ?, order_id FROM order_appreciator_details
                WHERE order_id = ? AND whatsapp_consent AND phone_encrypted IS NOT NULL
                """)) {
            insert.setObject(1, UUID.randomUUID());
            insert.setObject(2, orderId);
            int count = insert.executeUpdate();
            logger.atDebug().addKeyValue("layer", "repository").addKeyValue("queued", count).log("notification");
        }
    }

    @Override
    public List<Reservation> stale(Instant before, UUID after) {
        return transaction("scanStale", connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT id, order_id, operation, status, version, created_at FROM idempotency_keys
                    WHERE status = 'PROCESSING' AND updated_at <= ? AND id > ? ORDER BY id LIMIT 50
                    """)) {
                query.setTimestamp(1, Timestamp.from(before));
                query.setObject(2, after);
                try (var rows = query.executeQuery()) {
                    List<Reservation> result = new ArrayList<>();
                    while (rows.next()) result.add(reservation(rows));
                    return result;
                }
            }
        });
    }

    @Override
    public List<UUID> due(Instant now, UUID after) {
        return transaction("scanExpired", connection -> {
            try (var query = connection.prepareStatement("""
                    SELECT id FROM orders WHERE status IN ('CREATED','PAYMENT_PENDING')
                    AND expires_at <= ? AND id > ? ORDER BY id LIMIT 100
                    """)) {
                query.setTimestamp(1, Timestamp.from(now));
                query.setObject(2, after);
                try (var rows = query.executeQuery()) {
                    List<UUID> result = new ArrayList<>();
                    while (rows.next()) result.add(rows.getObject(1, UUID.class));
                    return result;
                }
            }
        });
    }
}
