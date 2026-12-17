package in.byw.order.catalogue.adapter.http;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.application.Deadline;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;

import in.byw.order.api.ApiResponse;
import in.byw.order.catalogue.application.PaymentFees;
import in.byw.order.catalogue.application.CatalogueFailure;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox")
public class PaymentFeeClient implements PaymentFees {
    private static final Logger logger = LoggerFactory.getLogger(PaymentFeeClient.class);
    private final HttpClient client;
    private final JsonMapper mapper;
    private final URI endpoint;
    private final String apiKey;

    @Autowired
    PaymentFeeClient(JsonMapper mapper, @Value("${PAYMENT_BASE_URL}") URI baseUrl,
                     @Value("${ORDER_TO_PAYMENT_KEY}") String apiKey) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(), mapper, baseUrl, apiKey);
    }

    public PaymentFeeClient(HttpClient client, JsonMapper mapper, URI baseUrl, String apiKey) {
        if (!apiKey.matches("[A-Za-z0-9_-]{43,128}") || baseUrl.getHost() == null || baseUrl.getUserInfo() != null
                || !("http".equals(baseUrl.getScheme()) || "https".equals(baseUrl.getScheme()))) {
            throw new IllegalStateException("Invalid Payment client configuration");
        }
        this.client = client;
        this.mapper = mapper;
        this.endpoint = baseUrl.resolve("/internal/v1/payments/fee-estimate");
        this.apiKey = apiKey;
    }

    private record FeeRequest(long appreciationAmountInPaise, String currency) {}

    @Override
    public Estimate estimate(long amountInPaise, String requestId, Deadline deadline) {
        byte[] body = mapper.writeValueAsBytes(new FeeRequest(amountInPaise, "INR"));
        for (int attempt = 1; ; attempt++) {
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", "estimateFee")
                    .addKeyValue("step", "send").addKeyValue("attempt", attempt).log("order_step");
            try {
                return send(body, requestId, deadline);
            } catch (CatalogueFailure.Timeout | CatalogueFailure.Unavailable failure) {
                // Only the read-only fee estimate can be retried.
                if (attempt >= 3 || Thread.currentThread().isInterrupted()) throw failure;
                long delay = java.util.concurrent.ThreadLocalRandom.current().nextLong(200, 2001);
                if (deadline.remaining().toMillis() <= delay) throw failure;
                logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", "estimateFee")
                        .addKeyValue("step", "retry").addKeyValue("delayMs", delay).log("order_step");
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new CatalogueFailure.Unavailable();
                }
            }
        }
    }

    private Estimate send(byte[] body, String requestId, Deadline deadline) {
        Duration remaining = deadline.remaining();
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(remaining.compareTo(Duration.ofSeconds(5)) < 0 ? remaining : Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("X-Request-ID", requestId)
                .header("X-Internal-API-Key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            deadline.remaining();
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", "estimateFee")
                    .addKeyValue("step", "validateResponse").addKeyValue("status", response.statusCode()).log("order_step");
            return validate(response);
        } catch (HttpTimeoutException timeout) {
            throw new CatalogueFailure.Timeout();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CatalogueFailure.Unavailable();
        } catch (IOException unavailable) {
            throw new CatalogueFailure.Unavailable();
        } catch (JacksonException invalid) {
            throw new CatalogueFailure.InvalidEstimate();
        }
    }

    private Estimate validate(HttpResponse<byte[]> response) {
        switch (response.statusCode()) {
            case 429, 503 -> throw new CatalogueFailure.Unavailable();
            case 504 -> throw new CatalogueFailure.Timeout();
            case 200 -> { }
            default -> throw new CatalogueFailure.InvalidEstimate();
        }
        String contentType = response.headers().firstValue("Content-Type").orElse("");
        if (!"application/json".equalsIgnoreCase(contentType.split(";", 2)[0].strip())) {
            throw new CatalogueFailure.InvalidEstimate();
        }
        ApiResponse<Estimate> envelope = mapper.readValue(response.body(), new TypeReference<>() {});
        if (envelope == null || !envelope.success() || !"PAYMENT_FEE_ESTIMATED".equals(envelope.code())
                || envelope.message() == null || envelope.message().isBlank() || envelope.timestamp() == null
                || envelope.requestId() == null || envelope.requestId().isBlank()
                || envelope.errors() == null || !envelope.errors().isEmpty() || envelope.data() == null) {
            throw new CatalogueFailure.InvalidEstimate();
        }
        return envelope.data();
    }
}
