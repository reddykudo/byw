package in.byw.payment.monitoring;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox & razorpay-test")
class QueueRepository {
    private final DataSource database;

    QueueRepository(DataSource database) {
        this.database = database;
    }

    record Queue(long backlog, double oldestSeconds, long failed) {}
    record Snapshot(Queue webhook, Queue outbox, Queue timing) {}

    Snapshot read() throws SQLException {
        String sql = """
                SELECT 1 AS position, count(*) FILTER (WHERE status <> 'FAILED'),
                       extract(epoch FROM now() - min(created_at) FILTER (WHERE status <> 'FAILED')),
                       count(*) FILTER (WHERE status = 'FAILED')
                FROM webhook_events WHERE status IN ('PENDING','PROCESSING','FAILED')
                UNION ALL
                SELECT 2 AS position, count(*) FILTER (WHERE status <> 'FAILED'),
                       extract(epoch FROM now() - min(created_at) FILTER (WHERE status <> 'FAILED')),
                       count(*) FILTER (WHERE status = 'FAILED')
                FROM outbox_events WHERE status IN ('PENDING','PROCESSING','FAILED')
                UNION ALL
                SELECT 3, count(*), extract(epoch FROM now() - min(created_at)), 0
                FROM payment_event_time_holds WHERE resolved_at IS NULL
                ORDER BY 1
                """;
        try (var connection = database.getConnection();
             var query = connection.prepareStatement(sql);
             var rows = query.executeQuery()) {
            return new Snapshot(next(rows), next(rows), next(rows));
        }
    }

    private Queue next(java.sql.ResultSet rows) throws SQLException {
        rows.next();
        return new Queue(rows.getLong(2), rows.getDouble(3), rows.getLong(4));
    }
}
