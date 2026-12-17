package in.byw.order.creation.adapter.http;

import com.sun.net.httpserver.HttpServer;
import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderPreparation;
import in.byw.order.creation.application.OrderStore;
import in.byw.order.creation.domain.CreateOrderRequest;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class OrderClientsTest {
    @Autowired JsonMapper mapper;
    private HttpServer server;
    private OrderClients clients;
    private final UUID contributorId = UUID.randomUUID();
    private final UUID paymentAccountId = UUID.randomUUID();
    private final String requestId = UUID.randomUUID().toString();
    private final AtomicReference<String> query = new AtomicReference<>();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> response = new AtomicReference<>();
    private final AtomicReference<String> key = new AtomicReference<>();
    private final AtomicReference<String> idempotency = new AtomicReference<>();

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/", exchange -> {
            query.set(exchange.getRequestURI().getQuery());
            key.set(exchange.getRequestHeaders().getFirst("X-Internal-API-Key"));
            idempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(exchange.getRequestMethod().equals("GET") ? 200 : 202, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        String url = "http://127.0.0.1:" + server.getAddress().getPort();
        var env = new MockEnvironment().withProperty("PAYMENT_BASE_URL", url).withProperty("CONTRIBUTOR_BASE_URL", url)
                .withProperty("ORDER_TO_CONTRIBUTOR_KEY", "c".repeat(43))
                .withProperty("ORDER_TO_PAYMENT_KEY", "p".repeat(43));
        clients = new OrderClients(env, mapper);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String envelope(String code, String data) {
        return """
                {"success":true,"code":"%s","message":"OK","data":%s,"errors":[],
                 "requestId":"%s","timestamp":"2026-12-17T00:00:00Z"}
                """.formatted(code, data, requestId);
    }

    private String approved() {
        return envelope("CONTRIBUTOR_ELIGIBILITY_FETCHED", """
                {"contributorId":"%s","username":"creator01","fullName":"Fixture",
                 "paymentAccountId":"%s","eligible":true,"reason":null}
                """.formatted(contributorId, paymentAccountId));
    }

    @Test
    void checksBothLookupModesAndRejectsContradictoryOrLegacyEvidence() {
        response.set(approved());
        var result = clients.eligibility("creator01", requestId, () -> Duration.ofSeconds(5));
        assertEquals(paymentAccountId, result.paymentAccountId());
        assertEquals("username=creator01", query.get());
        assertEquals("c".repeat(43), key.get());
        assertEquals(result, clients.eligibilityById(contributorId, requestId, () -> Duration.ofSeconds(5)));
        assertEquals("contributorId=" + contributorId, query.get());
        for (String malformed : new String[] {
                approved().replace("CONTRIBUTOR_ELIGIBILITY_FETCHED", "SANDBOX_ELIGIBILITY_FETCHED"),
                approved().replace(contributorId.toString(), UUID.randomUUID().toString()),
                approved().replace("\"" + paymentAccountId + "\"", "null"),
                approved().replace("null", "\"BANK_ACCOUNT_BLOCKED\""),
                approved().replace("\"eligible\":true", "\"eligible\":false")}) {
            response.set(malformed);
            var failure = assertThrows(CreationFailure.class,
                    () -> clients.eligibilityById(contributorId, requestId, () -> Duration.ofSeconds(5)));
            assertEquals(CreationFailure.Reason.INVALID_RESPONSE, failure.reason());
        }
    }

    @Test
    void sendsOnlyCommittedReferencesAndPricingToPayment() {
        UUID orderId = UUID.randomUUID();
        var item = new AppreciationItem(UUID.randomUUID(), "Tea", "🍵", 10000);
        var price = new CreateOrderRequest.Pricing(10000, 205, 37, 10242, "INR");
        var snapshot = new OrderPreparation.Snapshot(price, 1000, 1000, 9000, Instant.EPOCH, Instant.EPOCH.plusSeconds(1800));
        var order = new OrderStore.CreatedOrder(orderId, contributorId, paymentAccountId, item, snapshot);
        response.set(envelope("PAYMENT_ORDER_PROCESSING", """
                {"orderId":"%s","paymentOrderId":"%s","paymentRevision":1,"status":"UNKNOWN","checkout":null}
                """.formatted(orderId, UUID.randomUUID())));
        clients.createPayment(order, requestId, () -> Duration.ofSeconds(5));
        var sent = mapper.readTree(requestBody.get());
        assertEquals(5, sent.size());
        assertEquals(paymentAccountId.toString(), sent.get("paymentAccountId").asString());
        assertEquals(contributorId.toString(), sent.get("contributorId").asString());
        assertEquals(orderId.toString(), sent.get("orderId").asString());
        assertEquals(10242, sent.get("pricing").get("totalPayableInPaise").asLong());
        assertNotNull(sent.get("expiresAt"));
        assertEquals(orderId.toString(), idempotency.get());
        assertEquals("p".repeat(43), key.get());
    }

    @Test
    void exactRetryLookupUsesPaymentCredentialAndValidatesOperationEnvelope() {
        UUID operation = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        UUID aggregate = UUID.randomUUID();
        String data = """
                {"retryOperationId":"%s","orderId":"%s","paymentOrderId":"%s","operationStatus":"COMPLETED"}
                """.formatted(operation, order, aggregate);
        response.set(envelope("PAYMENT_RETRY_OPERATION_FETCHED", data));
        var result = clients.operation(operation, requestId, () -> Duration.ofSeconds(5));
        assertEquals(operation, result.retryOperationId());
        assertEquals(aggregate, result.paymentOrderId());
        assertEquals("p".repeat(43), key.get());
        assertEquals("", requestBody.get());
        response.set(envelope("PAYMENT_ORDER_FETCHED", data));
        assertThrows(in.byw.order.lifecycle.application.OrderProblem.class,
                () -> clients.operation(operation, requestId, () -> Duration.ofSeconds(5)));
    }
}
