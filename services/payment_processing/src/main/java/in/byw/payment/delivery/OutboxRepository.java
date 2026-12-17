package in.byw.payment.delivery;

import java.sql.*;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox & razorpay-test")
class OutboxRepository {
    record Event(UUID id, UUID orderId, String payload, long version, int attempts) {}

    private final DataSource database;
    OutboxRepository(DataSource database) { this.database = database; }

    Event claim() throws SQLException {
        String sql = """
                UPDATE outbox_events SET status='PROCESSING',attempt_count=attempt_count+1,
                    locked_until=now()+interval '60 seconds',next_attempt_at=NULL,
                    last_attempt_at=now(),updated_at=now(),version=version+1
                WHERE id=(SELECT id FROM outbox_events WHERE attempt_count<10 AND
                    ((status='PENDING' AND next_attempt_at<=now()) OR (status='PROCESSING' AND locked_until<=now()))
                    ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                RETURNING id,order_id,payload,version,attempt_count
                """;
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    UPDATE outbox_events SET status='FAILED',locked_until=NULL,last_error_code='LEASE_EXPIRED',
                        updated_at=now(),version=version+1
                    WHERE status='PROCESSING' AND locked_until<=now() AND attempt_count>=10
                    """);
            try (var row = statement.executeQuery(sql)) {
                if (!row.next()) return null;
                return new Event(row.getObject(1, UUID.class), row.getObject(2, UUID.class),
                        row.getString(3), row.getLong(4), row.getInt(5));
            }
        }
    }

    void finish(Event event, String status, String error, int delay) throws SQLException {
        try (var connection = database.getConnection(); var query = connection.prepareStatement("""
                UPDATE outbox_events SET status=?,locked_until=NULL,last_error_code=?,
                    delivered_at=CASE WHEN ?='DELIVERED' THEN now() END,
                    next_attempt_at=CASE WHEN ?='PENDING' THEN now()+?*interval '1 second' END,
                    updated_at=now(),version=version+1 WHERE id=? AND version=? AND status='PROCESSING'
                    AND locked_until>now()
                """)) {
            query.setString(1, status);
            query.setString(2, error);
            query.setString(3, status);
            query.setString(4, status);
            query.setInt(5, delay);
            query.setObject(6, event.id());
            query.setLong(7, event.version());
            query.executeUpdate();
        }
    }
}
