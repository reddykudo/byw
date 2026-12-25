package in.byw.order.whatsapp.adapter.persistence;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;

public final class DeliveryRepository {
    private final DataSource database;

    public DeliveryRepository(DataSource database) {
        this.database = database;
    }

    public String record(UUID jobId, String messageId, String status, Instant occurredAt) throws SQLException {
        // A callback can arrive before the worker commits the provider ID.
        String sql = """
                WITH matched AS (
                    SELECT id FROM whatsapp_notification_jobs
                    WHERE attempt_count > 0 AND (
                        (id = ? AND (provider_message_id = ? OR
                            (provider_message_id IS NULL AND status IN ('PROCESSING','UNKNOWN'))))
                        OR (?::uuid IS NULL AND provider_message_id = ?)
                    )
                ), saved AS (
                    INSERT INTO whatsapp_delivery_events(job_id, provider_message_id, delivery_status, occurred_at)
                    SELECT id, ?, ?, ? FROM matched WHERE (SELECT count(*) FROM matched) = 1
                    ON CONFLICT DO NOTHING RETURNING job_id
                )
                SELECT (SELECT count(*) FROM matched), (SELECT count(*) FROM saved)
                """;
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, jobId);
            statement.setString(2, messageId);
            statement.setObject(3, jobId);
            statement.setString(4, messageId);
            statement.setString(5, messageId);
            statement.setString(6, status);
            statement.setTimestamp(7, Timestamp.from(occurredAt));
            try (var rows = statement.executeQuery()) {
                rows.next();
                if (rows.getInt(1) != 1) return "unmatched";
                return rows.getInt(2) == 1 ? status : "duplicate";
            }
        }
    }
}
