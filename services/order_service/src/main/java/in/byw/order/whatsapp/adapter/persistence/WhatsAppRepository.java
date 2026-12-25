package in.byw.order.whatsapp.adapter.persistence;

import in.byw.order.whatsapp.application.NotificationStore;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;

public final class WhatsAppRepository implements NotificationStore {
    private final DataSource database;

    public WhatsAppRepository(DataSource database) {
        this.database = database;
    }

    @Override
    public int expire(Instant now) {
        return update("expire", """
                UPDATE whatsapp_notification_jobs
                SET status='UNKNOWN', last_error_code='LEASE_EXPIRED', locked_until=NULL,
                    updated_at=?, version=version+1
                WHERE status='PROCESSING' AND locked_until<=?
                """, now, now);
    }

    @Override
    public Optional<Job> claim(Instant now, Instant lockedUntil) {
        String sql = """
                WITH due AS (
                    SELECT id FROM whatsapp_notification_jobs
                    WHERE status='PENDING' AND next_attempt_at<=?
                    ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE whatsapp_notification_jobs j
                SET status='PROCESSING', next_attempt_at=NULL, attempt_count=attempt_count+1,
                    last_attempt_at=?, locked_until=?, updated_at=?, version=version+1, last_error_code=NULL
                FROM due WHERE j.id=due.id
                RETURNING j.id, j.order_id, j.attempt_count, j.version, j.locked_until
                """;
        // One auto-committed statement. Both the cursor and connection close before sending.
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setTimestamp(1, Timestamp.from(now));
            statement.setTimestamp(2, Timestamp.from(now));
            statement.setTimestamp(3, Timestamp.from(lockedUntil));
            statement.setTimestamp(4, Timestamp.from(now));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                var job = new Job(rows.getObject(1, UUID.class), rows.getObject(2, UUID.class),
                        rows.getInt(3), rows.getLong(4), rows.getTimestamp(5).toInstant());
                LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("layer", "repository")
                        .addKeyValue("operation", "claimWhatsApp").addKeyValue("jobId", job.id())
                        .addKeyValue("attempt", job.attempt()).log("order_step");
                return Optional.of(job);
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("WhatsApp claim failed");
        }
    }

    @Override
    public Optional<Recipient> recipient(Job job, Instant now) {
        String sql = """
                SELECT d.phone_encrypted, o.total_payable_in_paise
                FROM whatsapp_notification_jobs j
                JOIN orders o ON o.id=j.order_id
                JOIN order_appreciator_details d ON d.order_id=o.id
                WHERE j.id=? AND j.version=? AND j.status='PROCESSING' AND j.locked_until>?
                  AND o.status='SUCCESSFUL' AND d.whatsapp_consent AND d.phone_encrypted IS NOT NULL
                """;
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, job.id());
            statement.setLong(2, job.version());
            statement.setTimestamp(3, Timestamp.from(now));
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                return Optional.of(new Recipient(rows.getBytes(1), rows.getLong(2)));
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("WhatsApp eligibility read failed");
        }
    }

    @Override
    public boolean finish(Job job, Instant now, Status status, Instant next, String messageId, String code) {
        return update("finish", """
                UPDATE whatsapp_notification_jobs
                SET status=?, next_attempt_at=?, sent_at=?, provider_message_id=?, last_error_code=?,
                    locked_until=NULL, updated_at=?, version=version+1
                WHERE id=? AND version=? AND status='PROCESSING' AND locked_until>?
                """, status.name(), next, status == Status.SENT ? now : null, messageId, code,
                now, job.id(), job.version(), now) == 1;
    }

    private int update(String operation, String sql, Object... values) {
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < values.length; index++) {
                Object value = values[index];
                statement.setObject(index + 1, value instanceof Instant instant ? Timestamp.from(instant) : value);
            }
            return statement.executeUpdate();
        } catch (SQLException failure) {
            throw new IllegalStateException("WhatsApp " + operation + " failed");
        }
    }
}
