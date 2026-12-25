package in.byw.payment.investigation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class InvestigationRepository {
    private final DataSource database;

    InvestigationRepository(DataSource database) {
        this.database = database;
    }

    // One statement keeps the counters and timeline on the same committed snapshot.
    private static final String REPORT = """
        WITH payment AS (SELECT id, order_id, provider_order_id, status, amount_in_paise,
                                payment_revision, missing_event_time FROM payment_orders WHERE order_id = ?),
        history AS (
          SELECT 'Attempt' AS source, CASE WHEN a.is_accepted THEN 'Accepted' ELSE 'Attempt' END AS kind,
                 a.status AS state, a.provider_payment_id AS reference, NULL::integer AS attempts,
                 a.failure_code AS error_code, a.created_at AS recorded, a.captured_at AS occurred,
                 a.amount_in_paise AS amount, a.id AS tie, a.currency
            FROM payment_attempts a JOIN payment p ON a.payment_order_id=p.id
          UNION ALL
          SELECT 'Payment',e.event_type,e.new_status,NULL,NULL,NULL,e.created_at,e.occurred_at,NULL,e.id,NULL
            FROM payment_events e JOIN payment p ON e.payment_order_id=p.id
          UNION ALL
          SELECT 'Webhook',w.event_type,w.status,NULL,w.attempt_count,w.last_error_code,w.created_at,w.processed_at,NULL,w.id,NULL
            FROM webhook_events w JOIN payment p ON w.payload->>'providerOrderId'=p.provider_order_id
          UNION ALL
          SELECT 'Ledger',f.transaction_type,f.transaction_source,NULL,NULL,NULL,f.created_at,f.occurred_at,NULL,f.id,NULL
            FROM financial_transactions f JOIN payment p USING(order_id)
          UNION ALL
          SELECT 'Entry',l.entry_type,f.transaction_type,NULL,NULL,NULL,l.created_at,f.occurred_at,
                 l.amount_in_minor_units,l.id,l.currency
            FROM financial_entries l JOIN financial_transactions f ON f.id=l.financial_transaction_id
            JOIN payment p USING(order_id)
          UNION ALL
          SELECT 'Delivery',o.event_type,o.status,NULL,o.attempt_count,o.last_error_code,o.created_at,o.delivered_at,NULL,o.id,NULL
            FROM outbox_events o JOIN payment p USING(order_id)
          UNION ALL
          SELECT 'Timing hold',h.expected_status,CASE WHEN h.resolved_at IS NULL THEN 'OPEN' ELSE 'RESOLVED' END,
                 h.provider_payment_id,NULL,NULL,h.created_at,h.resolved_at,NULL,h.payment_order_id,NULL
            FROM payment_event_time_holds h JOIN payment p ON h.payment_order_id=p.id
        ), totals AS (
          SELECT bool_or(source='Timing hold' AND state='OPEN') AS held,
                 count(*) FILTER (WHERE source='Attempt' AND kind='Accepted' AND state='CAPTURED') AS accepted,
                 count(*) FILTER (WHERE source='Ledger' AND kind='PAYMENT_CAPTURE') AS captures,
                 count(*) FILTER (WHERE source='Ledger' AND kind='UNEXPECTED_CAPTURE') AS unexpected
            FROM history
        )
        SELECT p.*,t.*,h.* FROM payment p CROSS JOIN totals t LEFT JOIN history h ON true
        ORDER BY recorded DESC,tie DESC,reference LIMIT 101
        """;

    Optional<InvestigationService.Report> find(UUID orderId) throws SQLException {
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(REPORT)) {
            connection.setReadOnly(true);
            statement.setObject(1,orderId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) return Optional.empty();
                String provider = rows.getString("provider_order_id");
                String status = rows.getString("status");
                long amount = rows.getLong("amount_in_paise");
                long revision = rows.getLong("payment_revision");
                boolean held = rows.getBoolean("missing_event_time") || rows.getBoolean("held");
                long accepted = rows.getLong("accepted");
                long captures = rows.getLong("captures");
                long unexpected = rows.getLong("unexpected");
                var events = new ArrayList<InvestigationService.Event>();
                boolean truncated = false;
                do {
                    if (rows.getString("source") == null) break;
                    if (events.size() == 100) {
                        truncated = true;
                        break;
                    }
                    var occurred = rows.getTimestamp("occurred");
                    String error = rows.getString("error_code");
                    if (error != null && !error.matches("[A-Za-z_][A-Za-z0-9_]{0,99}")) error = "REDACTED";
                    events.add(new InvestigationService.Event(rows.getString("source"),rows.getString("kind"),
                            rows.getString("state"),rows.getString("reference"),rows.getObject("attempts",Integer.class),
                            error,rows.getTimestamp("recorded").toInstant(),occurred == null ? null : occurred.toInstant(),
                            rows.getObject("amount",Long.class),rows.getString("currency")));
                } while (rows.next());
                return Optional.of(new InvestigationService.Report(orderId,provider,status,amount,revision,held,
                        accepted,captures,unexpected,events,truncated));
            }
        }
    }
}
