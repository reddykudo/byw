package in.byw.order.lifecycle;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.profiles.active=sandbox,razorpay-test", "order.recovery.enabled=false",
        "whatsapp.enabled=false",
        "ORDER_AES_VERSION=1", "ORDER_AES_KEYS=1:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "ORDER_CURSOR_HMAC_KEY=BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBA",
        "ORDER_LOG_LEVEL=INFO"})
class OrderFlowIT {
    private static HttpServer server;
    private final UUID contributor = UUID.randomUUID();
    private final UUID account = UUID.randomUUID();
    private final UUID aggregate = UUID.randomUUID();
    private final UUID key = UUID.randomUUID();
    private final AtomicInteger retries = new AtomicInteger();
    private final Map<String, Object> checkout = Map.of("provider", "RAZORPAY", "keyId", "rzp_test_fixture",
            "providerOrderId", "order_example", "amountInPaise", 10242, "currency", "INR");
    private volatile JsonNode snapshot;
    private volatile boolean failed;
    @Autowired JsonMapper mapper;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) throws IOException {
        assertEquals("disposable-ci", System.getenv("ORDER_TEST_CLUSTER"));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        properties.add("ORDER_DB_URL", () -> System.getenv("ORDER_TEST_JDBC_URL"));
        properties.add("ORDER_DB_PASSWORD", () -> System.getenv("ORDER_TEST_PASSWORD"));
        properties.add("PAYMENT_BASE_URL", () -> base);
        properties.add("CONTRIBUTOR_BASE_URL", () -> base);
        properties.add("ORDER_TO_CONTRIBUTOR_KEY", () -> "a".repeat(43));
        properties.add("ORDER_TO_PAYMENT_KEY", () -> "b".repeat(43));
        properties.add("PAYMENT_TO_ORDER_KEY", () -> "p".repeat(43));
        properties.add("CONTRIBUTOR_TO_ORDER_KEY", () -> "c".repeat(43));
    }

    @AfterAll
    static void stop() { if (server != null) server.stop(0); }

    private void respond(HttpExchange exchange, int status, String code, Object data) throws IOException {
        byte[] bytes = mapper.writeValueAsBytes(Map.of("success", true, "code", code, "data", data,
                "errors", java.util.List.of(), "message", "OK", "requestId", exchange.getRequestHeaders().getFirst("X-Request-ID"),
                "timestamp", Instant.now()));
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void upstream(HttpExchange exchange) throws IOException {
        try (exchange) {
            String route = exchange.getRequestURI().getPath();
            if (route.endsWith("/eligibility")) {
                var result = mapper.createObjectNode().put("contributorId", contributor.toString())
                        .put("paymentAccountId", account.toString()).put("username", "creator01")
                        .put("fullName", "Fixture").put("eligible", true).putNull("reason");
                respond(exchange, 200, "CONTRIBUTOR_ELIGIBILITY_FETCHED", result);
            } else if (route.endsWith("/fee-estimate")) {
                respond(exchange, 200, "PAYMENT_FEE_ESTIMATED", Map.of("appreciationAmountInPaise", 10000,
                        "estimatedGatewayFeeInPaise", 205, "estimatedGatewayTaxInPaise", 37,
                        "totalPayableInPaise", 10242, "currency", "INR"));
            } else if (route.endsWith("/orders")) {
                snapshot = mapper.readTree(exchange.getRequestBody());
                respond(exchange, 201, "PAYMENT_ORDER_CREATED", Map.of("orderId", snapshot.get("orderId"),
                        "paymentOrderId", aggregate, "paymentRevision", 1, "status", "CREATED", "checkout", checkout));
            } else if (route.endsWith("/retry")) {
                var body = mapper.readTree(exchange.getRequestBody());
                if (key.toString().equals(exchange.getRequestHeaders().getFirst("Idempotency-Key"))
                        || !body.get("pricing").equals(snapshot.get("pricing")) || body.has("accountNumber")
                        || body.get("lastAppliedPaymentRevision").asLong() != 2) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                retries.incrementAndGet();
                respond(exchange, 200, "PAYMENT_RETRY_AUTHORIZED", Map.of("orderId", snapshot.get("orderId"),
                        "paymentOrderId", aggregate, "paymentRevision", 3, "paymentStatus", "CHECKOUT_READY", "checkout", checkout));
            } else {
                var result = mapper.createObjectNode().put("paymentOrderId", aggregate.toString())
                        .put("paymentStatus", failed ? "FAILED" : "CHECKOUT_READY").put("paymentRevision", failed ? 2 : 1)
                        .put("retryAllowed", failed).putNull("acceptedPayment").putNull("checkout");
                for (String name : java.util.List.of("orderId", "pricing", "expiresAt", "contributorId")) {
                    result.set(name, snapshot.get(name));
                }
                if (!failed) result.set("checkout", mapper.valueToTree(checkout));
                respond(exchange, 200, "PAYMENT_ORDER_FETCHED", result);
            }
        }
    }

    private void event(MockMvc mvc, String type, int revision, String evidence) throws Exception {
        String body = """
                {"eventId":"%s","eventVersion":1,"eventType":"%s","occurredAt":"%s","orderId":"%s",
                "contributorId":"%s","paymentOrderId":"%s","paymentRevision":%d,"data":%s}
                """.formatted(UUID.randomUUID(), type, Instant.now(), snapshot.get("orderId").asString(),
                contributor, aggregate, revision, evidence);
        for (boolean duplicate : new boolean[]{false, true}) {
            mvc.perform(post("/internal/v1/orders/payment-events").contentType("application/json")
                    .header("X-Internal-API-Key", "p".repeat(43)).content(body))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.duplicate").value(duplicate));
        }
    }

    @Test
    void orderThroughFailureRetryCaptureAndReceipt(@Autowired WebApplicationContext context) throws Exception {
        server.createContext("/internal/v1/", this::upstream);
        server.start();
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
        var catalogue = mvc.perform(get("/api/v1/appreciation-items")).andExpect(status().isOk()).andReturn();
        String item = mapper.readTree(catalogue.getResponse().getContentAsByteArray()).path("data").path("items")
                .get(0).get("id").asString();
        var body = """
                {"username":"creator01","appreciationItemId":"%s","confirmedPricing":{"priceInPaise":10000,
                "estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"}}
                """.formatted(item);
        mvc.perform(post("/api/v1/orders").header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content(body)).andExpect(status().isCreated());
        assertEquals(account.toString(), snapshot.path("paymentAccountId").asString());
        String path = "/api/v1/orders/" + snapshot.get("orderId").asString();
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.data.checkout.currency").value("INR"))
                .andExpect(jsonPath("$.data.paymentAccountId").doesNotExist())
                .andExpect(jsonPath("$.data.pricing.commissionAmountInPaise").doesNotExist());
        failed = true;
        event(mvc, "PAYMENT_FAILED", 2, """
                {"paymentId":"%s","paymentStatus":"FAILED","accepted":false,"failureCode":"OTHER","failedAt":"%s",
                "definitiveFailure":true,"hasUnresolvedPayments":false,"hasAcceptedPayment":false}
                """.formatted(UUID.randomUUID(), Instant.now()));
        mvc.perform(post(path + "/retry").header("Idempotency-Key", key).content(new byte[1025]))
                .andExpect(status().is(413));
        mvc.perform(post(path + "/retry").header("Idempotency-Key", key)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("PAYMENT_RETRY_READY"));
        assertEquals(1, retries.get());
        event(mvc, "PAYMENT_SUCCESSFUL", 4, """
                {"paymentId":"%s","paymentStatus":"CAPTURED","accepted":true,"appreciationAmountInPaise":10000,
                "commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,"estimatedGatewayFeeInPaise":205,
                "estimatedGatewayTaxInPaise":37,"totalPaidInPaise":10242,"currency":"INR","capturedAt":"%s"}
                """.formatted(UUID.randomUUID(), Instant.now()));
        mvc.perform(get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.data.receipt.totalPaidInPaise").value(10242))
                .andExpect(jsonPath("$.data.checkout").isEmpty());
    }
}
