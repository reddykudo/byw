package in.byw.order.events.adapter.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import in.byw.order.events.domain.PaymentEvent;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
class PaymentEventCodec {
    private static final Logger logger = LoggerFactory.getLogger(PaymentEventCodec.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "paymentEvent")
                .addKeyValue("step", step).log("order_step");
    }

    // These field orders are part of the permanent v1 deduplication hash.
    @JsonPropertyOrder({"eventId", "eventVersion", "eventType", "occurredAt", "orderId", "contributorId",
        "paymentOrderId", "paymentRevision", "data"})
    private interface EventOrder {}

    @JsonPropertyOrder({"paymentId", "paymentStatus", "accepted", "appreciationAmountInPaise",
            "commissionAmountInPaise", "contributorEntitlementInPaise", "estimatedGatewayFeeInPaise",
            "estimatedGatewayTaxInPaise", "totalPaidInPaise", "currency", "capturedAt"})
    private interface SuccessOrder {}

    @JsonPropertyOrder({"paymentId", "paymentStatus", "accepted", "failureCode", "failedAt",
            "definitiveFailure", "hasUnresolvedPayments", "hasAcceptedPayment"})
    private interface FailureOrder {}

    private final JsonMapper mapper;

    PaymentEventCodec(JsonMapper applicationMapper) {
        // Missing false flags or zero-valued fees must not silently become Java defaults.
        mapper = applicationMapper.rebuild()
                .addMixIn(PaymentEvent.class, EventOrder.class)
                .addMixIn(PaymentEvent.Success.class, SuccessOrder.class)
                .addMixIn(PaymentEvent.Failure.class, FailureOrder.class)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES).build();
    }

    private record Envelope(UUID eventId, int eventVersion, String eventType, Instant occurredAt,
                            UUID orderId, UUID contributorId, UUID paymentOrderId, long paymentRevision, JsonNode data) {}

    PaymentEvent decode(byte[] raw) {
        step("checkBodySize");
        if (raw.length == 0 || raw.length > 4096) {
            throw invalid();
        }
        try {
            step("parseEnvelope");
            JsonNode root = mapper.readTree(raw);
            requireUtc(root.path("occurredAt"));
            Envelope envelope = mapper.treeToValue(root, Envelope.class);
            if (!envelope.data().isObject()) {
                throw invalid();
            }
            JsonNode data = envelope.data();
            step("validateEvidence");
            PaymentEvent.Data evidence = switch (envelope.eventType()) {
                case "PAYMENT_SUCCESSFUL" -> {
                    requireUtc(data.path("capturedAt"));
                    yield mapper.treeToValue(data, PaymentEvent.Success.class);
                }
                case "PAYMENT_FAILED" -> {
                    requireUtc(data.path("failedAt"));
                    if (!data.path("failureCode").isString()) {
                        throw invalid();
                    }
                    yield mapper.treeToValue(data, PaymentEvent.Failure.class);
                }
                default -> throw invalid();
            };
            step("validateEvent");
            var event = new PaymentEvent(envelope.eventId(), envelope.eventVersion(), envelope.eventType(), envelope.occurredAt(),
                    envelope.orderId(), envelope.contributorId(), envelope.paymentOrderId(),
                    envelope.paymentRevision(), evidence);
            step("validated");
            return event;
        } catch (JacksonException malformed) {
            throw invalid();
        }
    }

    byte[] fingerprint(PaymentEvent event) {
        try {
            step("fingerprint");
            return MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(event));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private void requireUtc(JsonNode value) {
        if (!value.isString() || !value.asString().endsWith("Z")) {
            throw invalid();
        }
    }

    private IllegalArgumentException invalid() {
        step("rejected");
        return new IllegalArgumentException("Invalid payment event");
    }
}
