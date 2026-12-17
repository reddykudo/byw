package in.byw.payment.provider.razorpay;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import in.byw.payment.application.Deadline;
import in.byw.payment.provider.PaymentProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox & razorpay-test")
class RazorpayTestAdapter implements PaymentProvider {
    private static final String API = "https://api.razorpay.com/v1/";
    private static final Pattern ORDER = Pattern.compile("order_[A-Za-z0-9]{1,94}");
    private static final Pattern PAYMENT = Pattern.compile("pay_[A-Za-z0-9]{1,96}");
    private final HttpClient http;
    private final JsonMapper mapper;
    private final String authorization;

    @Autowired
    RazorpayTestAdapter(Environment environment, JsonMapper mapper) {
        this(environment, mapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    RazorpayTestAdapter(Environment environment, JsonMapper mapper, HttpClient http) {
        String keyId = environment.getProperty("RAZORPAY_KEY_ID", "");
        String secret = environment.getProperty("RAZORPAY_KEY_SECRET", "");
        if (environment.matchesProfiles("prod", "production") || !keyId.matches("rzp_test_[A-Za-z0-9]+")
                || secret.isBlank() || !secret.equals(secret.strip())) {
            throw new IllegalStateException("Razorpay requires isolated sandbox credentials");
        }
        this.authorization = "Basic " + Base64.getEncoder().encodeToString(
                (keyId + ":" + secret).getBytes(StandardCharsets.UTF_8));
        this.mapper = mapper;
        this.http = http;
    }

    @Override
    public ProviderOrder createOrder(OrderRequest request, Deadline deadline) {
        byte[] body = mapper.writeValueAsBytes(Map.of("receipt", request.orderId().toString(),
                "amount", request.amountInPaise(), "currency", request.currency(), "partial_payment", false));
        try {
            JsonNode result = send("orders", body, deadline);
            ProviderOrder order = readOrder(result);
            if (!order.matches(request) || !"created".equals(text(result, "status"))) {
                throw new CreationUnknown();
            }
            return order;
        } catch (EvidenceUnavailable invalid) {
            // A transport error or malformed reply cannot establish noncreation.
            throw new CreationUnknown();
        }
    }

    @Override
    public ProviderOrder findByReceipt(UUID receipt, Deadline deadline) {
        var result = send("orders?receipt=" + receipt, null, deadline);
        var items = result.path("items");
        if (!"collection".equals(text(result, "entity")) || !items.isArray() || items.size() != 1
                || !result.path("count").isIntegralNumber() || result.path("count").longValue() != 1) {
            throw new EvidenceUnavailable();
        }
        var order = readOrder(items.get(0));
        if (!receipt.equals(order.receipt())) throw new EvidenceUnavailable();
        return order;
    }

    @Override
    public ProviderOrder fetchOrder(String providerOrderId, Deadline deadline) {
        validateId(ORDER, providerOrderId);
        ProviderOrder order = readOrder(send("orders/" + providerOrderId, null, deadline));
        if (!providerOrderId.equals(order.providerOrderId())) {
            throw new EvidenceUnavailable();
        }
        return order;
    }

    @Override
    public PaymentEvidence fetchPayment(String providerPaymentId, Deadline deadline) {
        validateId(PAYMENT, providerPaymentId);
        PaymentEvidence payment = readPayment(send("payments/" + providerPaymentId, null, deadline));
        if (!providerPaymentId.equals(payment.providerPaymentId())) {
            throw new EvidenceUnavailable();
        }
        return payment;
    }

    @Override
    public List<PaymentEvidence> listOrderPayments(String providerOrderId, Deadline deadline) {
        validateId(ORDER, providerOrderId);
        JsonNode response = send("orders/" + providerOrderId + "/payments", null, deadline);
        JsonNode items = response.path("items");
        JsonNode count = response.path("count");
        if (!"collection".equals(text(response, "entity")) || !items.isArray()
                || !count.isIntegralNumber() || !count.canConvertToInt() || count.intValue() != items.size()) {
            throw new EvidenceUnavailable();
        }
        List<PaymentEvidence> payments = new ArrayList<>();
        for (JsonNode item : items) {
            var payment = readPayment(item);
            if (!providerOrderId.equals(payment.providerOrderId())) {
                throw new EvidenceUnavailable();
            }
            payments.add(payment);
        }
        return List.copyOf(payments);
    }

    private JsonNode send(String path, byte[] body, Deadline deadline) {
        Duration remaining = deadline.remaining();
        Duration timeout = remaining.compareTo(Duration.ofSeconds(10)) < 0 ? remaining : Duration.ofSeconds(10);
        var builder = HttpRequest.newBuilder(URI.create(API + path)).timeout(timeout)
                .header("Authorization", authorization).header("Accept", "application/json");
        if (body != null) {
            builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofByteArray(body));
        }
        try {
            var response = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            String mediaType = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
            if (response.statusCode() != 200 || !"application/json".equalsIgnoreCase(mediaType)) {
                throw new EvidenceUnavailable();
            }
            JsonNode result = mapper.readTree(response.body());
            if (result == null || !result.isObject()) {
                throw new EvidenceUnavailable();
            }
            return result;
        } catch (IOException | JacksonException failure) {
            throw new EvidenceUnavailable();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new EvidenceUnavailable();
        }
    }

    private ProviderOrder readOrder(JsonNode result) {
        String id = text(result, "id");
        validateId(ORDER, id);
        String receipt = text(result, "receipt");
        if (!"order".equals(text(result, "entity")) || !"INR".equals(text(result, "currency"))
                || !receipt.matches("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
            throw new EvidenceUnavailable();
        }
        return new ProviderOrder(id, UUID.fromString(receipt), amount(result), "INR");
    }

    private PaymentEvidence readPayment(JsonNode result) {
        String id = text(result, "id");
        String orderId = text(result, "order_id");
        validateId(PAYMENT, id);
        validateId(ORDER, orderId);
        String currency = text(result, "currency");
        if (!"payment".equals(text(result, "entity")) || !currency.matches("[A-Z]{3}")) {
            throw new EvidenceUnavailable();
        }
        PaymentStatus status = switch (text(result, "status")) {
            case "created" -> PaymentStatus.PENDING;
            case "authorized" -> PaymentStatus.AUTHORIZED;
            case "failed" -> PaymentStatus.FAILED;
            case "captured" -> PaymentStatus.CAPTURED;
            default -> throw new EvidenceUnavailable();
        };
        JsonNode captured = result.path("captured");
        if (!captured.isBoolean() || captured.booleanValue() != (status == PaymentStatus.CAPTURED)) {
            throw new EvidenceUnavailable();
        }
        // created_at is payment creation time. It is not proof of capture time.
        GatewayCharges charges = status == PaymentStatus.CAPTURED && currency.equals("INR")
                ? readCharges(result) : GatewayCharges.UNKNOWN;
        return new PaymentEvidence(id, orderId, amount(result), currency, status, null, null, charges);
    }

    private static GatewayCharges readCharges(JsonNode payment) {
        Long inclusiveFee = optionalCharge(payment.path("fee"));
        Long tax = optionalCharge(payment.path("tax"));
        if (inclusiveFee == null || tax == null) {
            return new GatewayCharges(null, tax);
        }
        if (tax > inclusiveFee) {
            throw new EvidenceUnavailable();
        }
        // Razorpay reports fee inclusive of GST. Ledger components must be disjoint.
        return new GatewayCharges(inclusiveFee - tax, tax);
    }

    private static Long optionalCharge(JsonNode value) {
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw new EvidenceUnavailable();
        }
        return value.longValue();
    }

    private static void validateId(Pattern pattern, String value) {
        if (value == null || !pattern.matcher(value).matches()) {
            throw new EvidenceUnavailable();
        }
    }

    private static String text(JsonNode result, String name) {
        var value = result.path(name);
        if (!value.isString() || value.asString().isBlank()) {
            throw new EvidenceUnavailable();
        }
        return value.asString();
    }

    private static long amount(JsonNode result) {
        var value = result.path("amount");
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) {
            throw new EvidenceUnavailable();
        }
        return value.longValue();
    }
}
