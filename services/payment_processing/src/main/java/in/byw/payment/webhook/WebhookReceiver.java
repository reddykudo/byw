package in.byw.payment.webhook;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Set;

import in.byw.payment.provider.razorpay.RazorpaySignatures;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@Profile("sandbox & razorpay-test")
class WebhookReceiver {
    private static final Set<String> EVENTS = Set.of("payment.authorized", "payment.captured", "payment.failed", "order.paid");
    private final RazorpaySignatures signatures;
    private final JsonMapper mapper;
    private final WebhookInbox inbox;

    WebhookReceiver(RazorpaySignatures signatures, JsonMapper mapper, WebhookInbox inbox) {
        this.signatures = signatures;
        this.mapper = mapper;
        this.inbox = inbox;
    }

    void receive(byte[] raw, String signature, String eventId, String requestId) {
        try {
            if (!signatures.verifyWebhook(raw, signature)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (IllegalStateException unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        if (eventId != null && !eventId.matches("[A-Za-z0-9_-]{1,255}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        JsonNode root;
        try {
            root = mapper.readTree(raw);
        } catch (JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (root == null || !"event".equals(text(root, "entity"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String event = text(root, "event");
        if (!EVENTS.contains(event)) {
            return;
        }
        JsonNode payment = root.at("/payload/payment/entity");
        String orderId = text(payment, "order_id");
        String paymentId = text(payment, "id");
        String currency = text(payment, "currency");
        String status = text(payment, "status");
        JsonNode amount = payment.path("amount");
        if (!"payment".equals(text(payment, "entity")) || !orderId.matches("order_[A-Za-z0-9]{1,94}")
                || !paymentId.matches("pay_[A-Za-z0-9]{1,96}") || !currency.matches("[A-Z]{3}")
                || !amount.isIntegralNumber() || !amount.canConvertToLong() || amount.longValue() <= 0
                || !Set.of("authorized", "captured", "failed").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var normalized = new WebhookInbox.Event(event, orderId, paymentId, amount.longValue(), currency, status);
        inbox.receive(eventId == null ? fallbackId(raw) : eventId, normalized, requestId);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return value.asString();
    }

    private static String fallbackId(byte[] raw) {
        try {
            return "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
