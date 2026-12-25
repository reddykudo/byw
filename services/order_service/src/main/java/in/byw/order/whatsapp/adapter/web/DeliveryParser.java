package in.byw.order.whatsapp.adapter.web;

import in.byw.order.whatsapp.adapter.persistence.DeliveryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class DeliveryParser {
    private final DeliveryRepository repository;
    private final MeterRegistry metrics;
    private final String accountId;
    private final String phoneId;

    public DeliveryParser(DeliveryRepository repository, MeterRegistry metrics, String accountId, String phoneId) {
        this.repository = repository;
        this.metrics = metrics;
        this.accountId = accountId;
        this.phoneId = phoneId;
    }

    public void accept(JsonNode payload) throws SQLException {
        if (!"whatsapp_business_account".equals(payload.path("object").asString(""))
                || !payload.path("entry").isArray()) throw new IllegalArgumentException();
        for (var entry : payload.path("entry")) {
            if (!accountId.equals(entry.path("id").asString(""))) {
                count("wrongAccount");
                continue;
            }
            for (var change : entry.path("changes")) {
                if (!"messages".equals(change.path("field").asString(""))) continue;
                var value = change.path("value");
                if (!phoneId.equals(value.path("metadata").path("phone_number_id").asString(""))) {
                    count("wrongSender");
                    continue;
                }
                for (var event : value.path("statuses")) record(event);
            }
        }
    }

    private void record(JsonNode event) throws SQLException {
        String status = event.path("status").asString("");
        if (!Set.of("sent", "delivered", "read", "failed").contains(status)) {
            count("ignored");
            return;
        }
        String messageId = event.path("id").asString("");
        String correlation = event.path("biz_opaque_callback_data").asString("");
        String seconds = event.path("timestamp").asString("");
        if (!messageId.matches("wamid[.][A-Za-z0-9_+/=.:-]{1,249}") || !seconds.matches("[1-9][0-9]{0,10}")
                || (!correlation.isEmpty() && !correlation.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) {
            count("malformed");
            return;
        }
        UUID jobId = correlation.isEmpty() ? null : UUID.fromString(correlation);
        count(repository.record(jobId, messageId, status, Instant.ofEpochSecond(Long.parseLong(seconds))));
    }

    public void count(String outcome) {
        if (Set.of("failed", "unmatched", "storageError", "malformed", "wrongAccount", "wrongSender").contains(outcome)) {
            org.slf4j.LoggerFactory.getLogger(getClass()).atWarn().addKeyValue("operation", "whatsapp")
                    .addKeyValue("step", outcome).log("delivery_event");
        }
        metrics.counter("order.whatsapp.webhooks", "outcome", outcome).increment();
    }
}
