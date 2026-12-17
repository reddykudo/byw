package in.byw.payment.webhook;

import java.sql.SQLException;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;
import tools.jackson.databind.json.JsonMapper;

@Repository
@Profile("sandbox & razorpay-test")
class WebhookInbox {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookInbox.class);
    private final DataSource database;
    private final JsonMapper mapper;

    WebhookInbox(DataSource database, JsonMapper mapper) {
        this.database = database;
        this.mapper = mapper;
    }

    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record Event(String eventType, String providerOrderId, String providerPaymentId,
                 long amountInMinorUnits, String currency, String status, Long eventCreatedAtSeconds) {
        Event(String eventType, String providerOrderId, String providerPaymentId,
              long amountInMinorUnits, String currency, String status) {
            this(eventType, providerOrderId, providerPaymentId, amountInMinorUnits, currency, status, null);
        }
    }

    void receive(String eventId, Event event, String requestId) {
        String insert = """
                INSERT INTO webhook_events (id, provider, provider_event_id, event_type, payload, request_id)
                VALUES (?, 'RAZORPAY', ?, ?, ?::jsonb, ?)
                ON CONFLICT (provider, provider_event_id) DO NOTHING
                """;
        String compare = """
                SELECT event_type = ? AND payload = CASE
                    WHEN jsonb_exists(payload, 'eventCreatedAtSeconds') THEN ?::jsonb
                    ELSE ?::jsonb - 'eventCreatedAtSeconds' END AS identical
                FROM webhook_events WHERE provider = 'RAZORPAY' AND provider_event_id = ?
                """;
        String payload = mapper.writeValueAsString(event);
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try {
                int inserted;
                try (var statement = connection.prepareStatement(insert)) {
                    statement.setObject(1, UUID.randomUUID());
                    statement.setString(2, eventId);
                    statement.setString(3, event.eventType());
                    statement.setString(4, payload);
                    statement.setString(5, requestId);
                    inserted = statement.executeUpdate();
                }
                if (inserted == 0) {
                    // A new statement gets a fresh READ COMMITTED snapshot after a competing insert.
                    try (var statement = connection.prepareStatement(compare)) {
                        statement.setString(1, event.eventType());
                        statement.setString(2, payload);
                        statement.setString(3, payload);
                        statement.setString(4, eventId);
                        try (var rows = statement.executeQuery()) {
                            if (!rows.next() || !rows.getBoolean("identical")) {
                                LOG.atError().addKeyValue("operation", "WebhookInbox").log("Conflicting Razorpay webhook identity");
                                throw new PaymentFailure(CONFLICT);
                            }
                        }
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new PaymentFailure(SERVICE_UNAVAILABLE);
        }
    }
}
