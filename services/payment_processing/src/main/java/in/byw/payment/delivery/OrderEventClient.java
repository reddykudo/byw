package in.byw.payment.delivery;

import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox & razorpay-test")
class OrderEventClient {
    private final JsonMapper mapper;
    private final String key;
    private final URI endpoint;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    OrderEventClient(JsonMapper mapper, @Value("${ORDER_BASE_URL:}") String url,
                  @Value("${PAYMENT_TO_ORDER_KEY:}") String key) {
        this.mapper = mapper;
        this.key = key;
        endpoint = url.isBlank() ? null : URI.create(url).resolve("/internal/v1/orders/payment-events");
        if (endpoint != null && !key.matches("[A-Za-z0-9_-]{43,128}")) {
            throw new IllegalStateException("Order delivery requires a scoped key");
        }
    }

    boolean configured() {
        return endpoint != null;
    }

    record Response(int status, boolean acknowledged) {}

    Response send(OutboxRepository.Event event) throws InterruptedException {
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(15))
                .header("Content-Type","application/json").header("X-Internal-API-Key",key)
                .header("X-Request-ID",UUID.randomUUID().toString())
                .POST(HttpRequest.BodyPublishers.ofString(event.payload())).build();
        int code = 0;
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            code = response.statusCode();
            String media = response.headers().firstValue("Content-Type").orElse("").split(";",2)[0].strip();
            if (code == 200 && "application/json".equalsIgnoreCase(media) && acknowledged(event, response.body())) {
                return new Response(code, true);
            }
        } catch (IOException | JacksonException unavailable) {
            // A missing acknowledgement does not prove the event was lost.
        }
        return new Response(code, false);
    }

    private boolean acknowledged(OutboxRepository.Event event, byte[] body) {
        var response = mapper.readTree(body);
        if (response == null || !response.path("success").isBoolean() || !response.path("success").booleanValue()) return false;
        var data = response.path("data");
        if (!data.path("duplicate").isBoolean()) return false;
        String code = data.path("duplicate").booleanValue() ? "PAYMENT_EVENT_ALREADY_PROCESSED" : "PAYMENT_EVENT_PROCESSED";
        return code.equals(response.path("code").asString()) && event.id().toString().equals(data.path("eventId").asString())
                && event.orderId().toString().equals(data.path("orderId").asString());
    }
}
