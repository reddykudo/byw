package in.byw.order.creation.adapter.http;

import in.byw.order.lifecycle.application.PaymentGateway;
import in.byw.order.lifecycle.application.OrderProblem;
import in.byw.order.lifecycle.domain.Order;
import in.byw.order.lifecycle.domain.Aggregate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.api.ApiResponse;
import in.byw.order.application.Deadline;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderGateway;
import in.byw.order.creation.application.OrderStore;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox & razorpay-test")
public class OrderClients implements OrderGateway, PaymentGateway {
    private static final Logger logger = LoggerFactory.getLogger(OrderClients.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", "orderClient")
                .addKeyValue("step", step).log("order_step");
    }

    private static final Set<String> REASONS = Set.of(
            "CONTRIBUTOR_INACTIVE", "CONTRIBUTOR_BLOCKED", "BANK_ACCOUNT_NOT_REGISTERED",
            "BANK_ACCOUNT_NOT_VERIFIED", "BANK_ACCOUNT_INACTIVE", "BANK_ACCOUNT_BLOCKED");
    private final JsonMapper mapper;
    private final HttpClient client;
    private final URI contributor;
    private final URI payment;
    private final String contributorKey;
    private final String paymentKey;

    @Autowired
    OrderClients(Environment environment, JsonMapper mapper) {
        this(environment, mapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    OrderClients(Environment environment, JsonMapper mapper, HttpClient client) {
        this.mapper = mapper;
        this.client = client;
        contributor = URI.create(environment.getRequiredProperty("CONTRIBUTOR_BASE_URL"));
        payment = URI.create(environment.getRequiredProperty("PAYMENT_BASE_URL"));
        contributorKey = environment.getRequiredProperty("ORDER_TO_CONTRIBUTOR_KEY");
        paymentKey = environment.getRequiredProperty("ORDER_TO_PAYMENT_KEY");
        if (contributorKey.equals(paymentKey) || !contributorKey.matches("[A-Za-z0-9_-]{43,128}")
                || !paymentKey.matches("[A-Za-z0-9_-]{43,128}") || environment.matchesProfiles("prod", "production")) {
            throw new IllegalStateException("Invalid sandbox service configuration");
        }
    }

    private record PaymentRequest(UUID orderId, UUID contributorId, UUID paymentAccountId,
                                  Order.Amounts pricing, Instant expiresAt) {}

    @Override
    public Eligibility eligibility(String username, String requestId, Deadline deadline) {
        return lookup(username, null, requestId, deadline);
    }

    @Override
    public Eligibility eligibilityById(UUID contributorId, String requestId, Deadline deadline) {
        return lookup(null, contributorId, requestId, deadline);
    }

    private Eligibility lookup(String username, UUID contributorId, String requestId, Deadline deadline) {
        String query = username == null ? "contributorId=" + contributorId : "username=" + username;
        step("buildEligibilityRequest");
        var request = HttpRequest.newBuilder(contributor.resolve("/internal/v1/contributors/eligibility?" + query))
                .header("X-Internal-API-Key", contributorKey).header("X-Request-ID", requestId)
                .timeout(timeout(deadline, 5)).build();
        step("send");
        var response = send(request);
        logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "received").addKeyValue("status", response.statusCode()).log("order_step");
        if (response.statusCode() == 404) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.CONTRIBUTOR_NOT_FOUND);
        }
        step("validateEligibility");
        ApiResponse<Eligibility> envelope = decode(response, new TypeReference<>() {});
        var result = envelope.data();
        if (response.statusCode() != 200 || !"CONTRIBUTOR_ELIGIBILITY_FETCHED".equals(envelope.code())
                || result.contributorId() == null || result.username() == null || !result.username().matches("[a-z0-9]{7,20}")
                || (username != null && !username.equals(result.username()))
                || (contributorId != null && !contributorId.equals(result.contributorId()))
                || !consistentEligibility(result)
                || result.fullName() == null || result.fullName().isBlank()) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
        step("responseAccepted");
        return result;
    }

    private boolean consistentEligibility(Eligibility result) {
        if (result.eligible()) return result.paymentAccountId() != null && result.reason() == null;
        return result.paymentAccountId() == null && result.reason() != null && REASONS.contains(result.reason());
    }

    @Override
    public Payment createPayment(OrderStore.CreatedOrder order, String requestId, Deadline deadline) {
        step("buildPaymentRequest");
        var snapshot = order.snapshot();
        var price = snapshot.pricing();
        var pricing = new Order.Amounts(price.priceInPaise(), snapshot.commissionAmountInPaise(),
                snapshot.contributorEntitlementInPaise(), price.estimatedGatewayFeeInPaise(),
                price.estimatedGatewayTaxInPaise(), price.totalPayableInPaise(), price.currency());
        var body = new PaymentRequest(order.orderId(), order.contributorId(), order.paymentAccountId(),
                pricing, snapshot.expiresAt());
        var request = HttpRequest.newBuilder(payment.resolve("/internal/v1/payments/orders"))
                .header("X-Internal-API-Key", paymentKey).header("X-Request-ID", requestId)
                .header("Idempotency-Key", order.orderId().toString()).header("Content-Type", "application/json")
                .timeout(timeout(deadline, 15)).POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)))
                .build();
        step("send");
        var response = send(request);
        logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "received").addKeyValue("status", response.statusCode()).log("order_step");
        step("validatePayment");
        ApiResponse<Payment> envelope = decode(response, new TypeReference<>() {});
        Payment result = envelope.data();
        if (!order.orderId().equals(result.orderId()) || result.paymentOrderId() == null || result.paymentRevision() <= 0) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
        if (response.statusCode() == 202 && "PAYMENT_ORDER_PROCESSING".equals(envelope.code())
                && "UNKNOWN".equals(result.status()) && result.checkout() == null) {
            step("responseAccepted");
            return result;
        }
        if (response.statusCode() != 201 || !"PAYMENT_ORDER_CREATED".equals(envelope.code())
                || !"CREATED".equals(result.status())) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
        step("validateCheckout");
        var checkout = result.checkout();
        if (checkout != null && !Aggregate.validCheckout(checkout, price.totalPayableInPaise())) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
        step("responseAccepted");
        return result;
    }

    private HttpRequest.Builder paymentRequest(String path, String requestId, Deadline deadline, int seconds) {
        return HttpRequest.newBuilder(payment.resolve("/internal/v1/payments/" + path))
                .header("X-Internal-API-Key", paymentKey).header("X-Request-ID", requestId)
                .timeout(timeout(deadline, seconds));
    }

    private HttpResponse<byte[]> readPayment(String path, String requestId, Deadline deadline) {
        var response = send(paymentRequest(path, requestId, deadline, 5).build());
        if (response.statusCode() == 404 || response.statusCode() >= 500) {
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
        return response;
    }

    @Override
    public Aggregate fetch(UUID orderId, String requestId, Deadline deadline) {
        step("readPaymentAggregate");
        var response = readPayment("orders/by-order/" + orderId, requestId, deadline);
        ApiResponse<Aggregate> result = decode(response, new TypeReference<>() {});
        // Missing zero-valued fees must never pass snapshot comparison.
        var data = mapper.readTree(response.body()).path("data");
        if (data.path("pricing").size() != 7 || !data.has("checkout") || !data.has("acceptedPayment")) {
            throw OrderProblem.invalidPayment();
        }
        if (response.statusCode() != 200 || !"PAYMENT_ORDER_FETCHED".equals(result.code())) {
            throw OrderProblem.invalidPayment();
        }
        return result.data();
    }

    @Override
    public Operation operation(UUID reservationId, String requestId, Deadline deadline) {
        step("readRetryOperation");
        var response = readPayment("retry-operations/" + reservationId, requestId, deadline);
        ApiResponse<Operation> result = decode(response, new TypeReference<>() {});
        if (response.statusCode() != 200 || !"PAYMENT_RETRY_OPERATION_FETCHED".equals(result.code())
                || result.data().paymentOrderId() == null) throw OrderProblem.invalidPayment();
        return result.data();
    }

    private record RetryRequest(UUID contributorId, Order.Amounts pricing, long lastAppliedPaymentRevision,
                                Instant expiresAt) {}

    @Override
    public Retry authorize(Order order, UUID reservationId, String requestId, Deadline deadline) {
        step("authorizePaymentRetry");
        var body = new RetryRequest(order.contributorId(), order.amounts(), order.revision(), order.expiresAt());
        var request = paymentRequest("orders/by-order/" + order.id() + "/retry", requestId, deadline, 15)
                .header("Idempotency-Key", reservationId.toString()).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body))).build();
        var response = send(request);
        if (response.statusCode() == 409) {
            try {
                var error = mapper.readTree(response.body());
                String code = error.path("code").asString("");
                if (error.path("success").isBoolean() && !error.path("success").asBoolean()) {
                    switch (code) {
                        case "CHECKOUT_ALREADY_AVAILABLE", "PAYMENT_RETRY_NOT_ALLOWED", "PAYMENT_RETRY_IN_PROGRESS" ->
                                throw OrderProblem.conflict(code);
                        case "PAYMENT_ORDER_EXPIRED" -> throw OrderProblem.conflict("ORDER_EXPIRED");
                    }
                }
            } catch (JacksonException invalid) {
                throw OrderProblem.invalidPayment();
            }
            throw OrderProblem.invalidPayment();
        }
        ApiResponse<Retry> result = decode(response, new TypeReference<>() {});
        var reply = result.data();
        if (response.statusCode() == 202 && "PAYMENT_RETRY_PROCESSING".equals(result.code())
                && "PROCESSING".equals(reply.paymentStatus()) && reply.checkout() == null
                && reply.acceptedPayment() == null) return reply;
        if (response.statusCode() == 200) {
            if ("PAYMENT_RETRY_AUTHORIZED".equals(result.code()) && "CHECKOUT_READY".equals(reply.paymentStatus())) return reply;
            if ("PAYMENT_ALREADY_SUCCESSFUL".equals(result.code()) && "SUCCESSFUL".equals(reply.paymentStatus())
                    && reply.checkout() == null && reply.acceptedPayment() != null) return reply;
        }
        throw OrderProblem.invalidPayment();
    }

    private Duration timeout(Deadline deadline, int seconds) {
        var remaining = deadline.remaining();
        var limit = Duration.ofSeconds(seconds);
        return remaining.compareTo(limit) < 0 ? remaining : limit;
    }

    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("method", request.method())
                    .addKeyValue("status", response.statusCode()).log("upstream_response");
            return response;
        } catch (HttpTimeoutException timeout) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.TIMEOUT);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        } catch (IOException unavailable) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
    }

    private <T> ApiResponse<T> decode(HttpResponse<byte[]> response, TypeReference<ApiResponse<T>> type) {
        if (response.statusCode() == 429 || response.statusCode() == 503) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
        if (response.statusCode() == 504) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.TIMEOUT);
        }
        String media = response.headers().firstValue("Content-Type").orElse("").split(";", 2)[0].strip();
        if (!"application/json".equalsIgnoreCase(media)) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
        try {
            ApiResponse<T> envelope = mapper.readValue(response.body(), type);
            if (envelope == null || !envelope.success() || envelope.errors() == null || !envelope.errors().isEmpty()
                    || envelope.data() == null || envelope.timestamp() == null || envelope.message() == null
                    || envelope.message().isBlank() || envelope.requestId() == null || envelope.requestId().isBlank()) {
                step("upstreamFailure");
                throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
            }
            return envelope;
        } catch (JacksonException invalid) {
            step("upstreamFailure");
            throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
        }
    }
}
