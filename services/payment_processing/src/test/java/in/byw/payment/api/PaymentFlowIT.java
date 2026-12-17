package in.byw.payment.api;

import com.sun.net.httpserver.HttpServer;
import in.byw.payment.creation.PaymentOrderRequest;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@EnabledIfEnvironmentVariable(named="PAYMENT_TEST_CLUSTER", matches="disposable-ci")
@ActiveProfiles({"sandbox","razorpay-test"})
@SpringBootTest(properties={
        "spring.datasource.url=${PAYMENT_TEST_JDBC_URL}", "spring.datasource.password=${PAYMENT_TEST_PASSWORD}",
        "ORDER_TO_PAYMENT_KEY=order_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "CONTRIBUTOR_TO_PAYMENT_KEY=contributor_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "PAYMENT_TO_ORDER_KEY=delivery_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "GATEWAY_FEE_BPS=200", "GATEWAY_TAX_BPS=1800", "PAYMENT_SANDBOX_REUSE=true",
        "RAZORPAY_KEY_ID=rzp_test_fixture", "RAZORPAY_KEY_SECRET=checkoutFixture",
        "RAZORPAY_WEBHOOK_SECRET=webhookFixture","PAYMENT_WORKER_START_DELAY=1h"
})
// Each scenario gets its own caller budget, independent of test order and execution speed.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PaymentFlowIT {
    @Autowired in.byw.payment.monitoring.QueueMetrics queues;
    @Autowired io.micrometer.core.instrument.MeterRegistry registry;
    private static final String PATH = "/internal/v1/payments/orders";
    private static final String KEY = "order_fixture_abcdefghijklmnopqrstuvwxyz123456";
    private static HttpServer server;
    @Autowired in.byw.payment.delivery.OrderDelivery orderDelivery;
    @Autowired in.byw.payment.lifecycle.RecoveryService recoveryService;
    @Autowired in.byw.payment.webhook.WebhookWorker webhookWorker;
    @Autowired WebApplicationContext context;
    @Autowired RequestIdFilter filter;
    @Autowired JsonMapper mapper;
    @Autowired DataSource database;
    @MockitoBean PaymentProvider provider;
    private MockMvc mvc;
    private final UUID id = UUID.randomUUID();
    private final String order = "order_" + id.toString().replace("-", "");
    private final String payment = "pay_" + id.toString().replace("-", "");
    private final PaymentOrderRequest request = new PaymentOrderRequest(id, UUID.randomUUID(), UUID.randomUUID(),
            new PaymentOrderRequest.Pricing(10000,100,9900,205,37,10242,"INR"),
            Instant.now().plusSeconds(1800).truncatedTo(ChronoUnit.MICROS));

    @BeforeAll
    static void startOrderStub() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.start();
    }

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        registry.add("ORDER_BASE_URL", () -> "http://127.0.0.1:" + server.getAddress().getPort());
    }

    @AfterAll static void close() { if (server != null) server.stop(0); }

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filter).build();
        var remote = new ProviderOrder(order,id,10242,"INR");
        when(provider.createOrder(any(),any())).thenReturn(remote);
        when(provider.fetchOrder(eq(order),any())).thenReturn(remote);
        when(provider.findByReceipt(eq(id),any())).thenReturn(remote);
    }

    private MockHttpServletResponse send(String path, UUID key, Object body) throws Exception {
        return mvc.perform(post(path).header("X-Internal-API-Key", KEY).header("Idempotency-Key",key.toString())
                .contentType("application/json").content(mapper.writeValueAsBytes(body))).andReturn().getResponse();
    }

    private JsonNode read(String path) throws Exception {
        var response = mvc.perform(get(path).header("X-Internal-API-Key", KEY)).andReturn().getResponse();
        assertEquals(200,response.getStatus());
        return mapper.readTree(response.getContentAsByteArray()).path("data");
    }

    private JsonNode status() throws Exception { return read(PATH+"/by-order/"+id); }

    private String sign(String secret, String body) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
    }

    private int callback(String signature) throws Exception {
        var body = Map.of("orderId",id,"providerOrderId",order,"providerPaymentId",payment,"providerSignature",signature);
        return mvc.perform(post("/api/v1/payments/verify").contentType("application/json")
                .content(mapper.writeValueAsBytes(body))).andReturn().getResponse().getStatus();
    }

    private void reconcile() throws Exception {
        try (var connection=database.getConnection(); var sql=connection.prepareStatement(
                "UPDATE payment_orders SET discovery_due_at=now()-interval '1 year' WHERE order_id=?")) {
            sql.setObject(1,id);
            sql.executeUpdate();
        }
        recoveryService.reconcile();
    }

    @Test void lostCreateAndFailedAttemptAllowOneExplicitRetry() throws Exception {
        when(provider.createOrder(any(),any())).thenThrow(new CreationUnknown());
        assertEquals(202,send(PATH,id,request).getStatus());
        assertEquals("UNKNOWN",status().path("paymentStatus").asString());
        reconcile();
        assertEquals("CHECKOUT_READY",status().path("paymentStatus").asString());
        var failed = new PaymentEvidence(payment,order,10242,"INR",PaymentStatus.FAILED,null,Instant.now());
        when(provider.listOrderPayments(eq(order),any())).thenReturn(List.of(failed));
        reconcile();
        var state = status();
        assertTrue(state.path("retryAllowed").asBoolean());
        var body = Map.of("contributorId",request.contributorId(),"pricing",request.pricing(),"expiresAt",request.expiresAt(),
                "lastAppliedPaymentRevision",state.path("paymentRevision").longValue());
        UUID key = UUID.randomUUID();
        String path = PATH+"/by-order/"+id+"/retry";
        var unrelated = new PaymentEvidence(payment + "B", order, 10242, "INR", PaymentStatus.FAILED, null, Instant.now());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(unrelated));
        assertEquals(409, send(path, key, body).getStatus());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(failed));
        assertEquals(200,send(path,key,body).getStatus());
        assertEquals(409,send(path,key,body).getStatus());
        assertEquals("COMPLETED",read("/internal/v1/payments/retry-operations/"+key).path("operationStatus").asString());
        assertEquals("CHECKOUT_READY",status().path("paymentStatus").asString());
        verify(provider,times(1)).createOrder(any(),any());
    }

    @Test void discoveryWithoutProviderTimingSuppressesCheckoutUntilVerified() throws Exception {
        assertEquals(201,send(PATH,id,request).getStatus());
        var incomplete = new PaymentEvidence(payment,order,10242,"INR",PaymentStatus.CAPTURED,null);
        when(provider.listOrderPayments(eq(order),any())).thenReturn(List.of(incomplete));
        reconcile();
        var pending = status();
        assertEquals("PAYMENT_IN_PROGRESS",pending.path("paymentStatus").asString());
        assertTrue(pending.path("checkout").isNull());
        assertFalse(pending.path("retryAllowed").asBoolean());
        assertTrue(pending.path("acceptedPayment").isNull());
        var capture = new PaymentEvidence(payment,order,10242,"INR",PaymentStatus.CAPTURED,Instant.now());
        when(provider.listOrderPayments(eq(order),any())).thenReturn(List.of(capture));
        reconcile();
        assertEquals("SUCCESSFUL",status().path("paymentStatus").asString());
        assertCaptureSource("RECONCILIATION");
    }

    @Test void unrelatedFailureCannotReleaseAnUntimedCapture() throws Exception {
        assertEquals(201, send(PATH, id, request).getStatus());
        var untimed = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.CAPTURED, null);
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(untimed));
        reconcile();
        reconcile();
        queues.refresh();
        assertTrue(registry.get("payment.queue.backlog").tag("queue", "event_time").gauge().value() >= 1);

        var other = new PaymentEvidence(payment + "B", order, 10242, "INR", PaymentStatus.FAILED, null, Instant.now());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(other));
        reconcile();
        var state = status();
        assertEquals("PAYMENT_IN_PROGRESS", state.path("paymentStatus").asString());
        assertFalse(state.path("retryAllowed").asBoolean());
        assertTrue(state.path("checkout").isNull());

        try (var connection = database.getConnection();
             var query = connection.prepareStatement("""
                     SELECT payload->'data'->>'hasUnresolvedPayments' FROM outbox_events
                     WHERE order_id=? AND event_type='PAYMENT_FAILED'
                     """)) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertTrue(rows.getBoolean(1));
                assertFalse(rows.next());
            }
        }
        var verified = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.CAPTURED, Instant.now());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(other, verified));
        reconcile();
        assertEquals("SUCCESSFUL", status().path("paymentStatus").asString());
        assertCaptureSource("RECONCILIATION");
    }

    @Test void failureRequiresItsOwnVerifiedTimeBeforeRetry() throws Exception {
        assertEquals(201, send(PATH, id, request).getStatus());
        var untimed = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.FAILED, null);
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(untimed));
        reconcile();
        assertFalse(status().path("retryAllowed").asBoolean());
        var timed = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.FAILED, null, Instant.now());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(timed));
        reconcile();
        assertTrue(status().path("retryAllowed").asBoolean());
    }

    @Test void retryRechecksForNewEvidenceUnderLock() throws Exception {
        assertEquals(201, send(PATH, id, request).getStatus());
        var failed = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.FAILED, null, Instant.now());
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(failed));
        reconcile();
        var state = status();
        assertTrue(state.path("retryAllowed").asBoolean());

        // A signed callback arrives while retry is outside the transaction fetching evidence.
        String other = payment + "B";
        var capture = new PaymentEvidence(other, order, 10242, "INR", PaymentStatus.CAPTURED, null);
        when(provider.fetchPayment(eq(other), any())).thenReturn(capture);
        when(provider.listOrderPayments(eq(order), any())).thenAnswer(call -> {
            var callback = Map.of("orderId", id, "providerOrderId", order, "providerPaymentId", other,
                    "providerSignature", sign("checkoutFixture", order + "|" + other));
            assertEquals(202, mvc.perform(post("/api/v1/payments/verify").contentType("application/json")
                    .content(mapper.writeValueAsBytes(callback))).andReturn().getResponse().getStatus());
            return List.of(failed);
        });
        var body = Map.of("contributorId", request.contributorId(), "pricing", request.pricing(),
                "expiresAt", request.expiresAt(), "lastAppliedPaymentRevision", state.path("paymentRevision").longValue());
        assertEquals(409, send(PATH + "/by-order/" + id + "/retry", UUID.randomUUID(), body).getStatus());
        var pending = status();
        assertFalse(pending.path("retryAllowed").asBoolean());
        assertTrue(pending.path("checkout").isNull());
    }

    @Test void verificationBoundsInputAndLimitsInvalidSignatures() throws Exception {
        assertEquals(201,send(PATH,id,request).getStatus());
        assertEquals(413,mvc.perform(post("/api/v1/payments/verify").contentType("application/json")
                .content("x".repeat(4097))).andReturn().getResponse().getStatus());
        for (int count=0; count<5; count++) assertEquals(400,callback("0".repeat(64)));
        assertEquals(429,callback("0".repeat(64)));
        verify(provider,never()).fetchPayment(any(),any());
    }

    @Test void signedCallbackWaitsForEvidenceAndWebhookCommitsOnlyOnce() throws Exception {
        assertEquals(201,send(PATH,id,request).getStatus());
        assertEquals(401,mvc.perform(get(PATH+"/by-order/"+id)).andReturn().getResponse().getStatus());
        assertEquals(400,callback("0".repeat(64)));
        verify(provider,never()).fetchPayment(any(),any());
        var signature = sign("checkoutFixture",order+"|"+payment);
        var incomplete = new PaymentEvidence(payment,order,10242,"INR",PaymentStatus.CAPTURED,null);
        when(provider.fetchPayment(eq(payment),any())).thenReturn(incomplete);
        assertEquals(202,callback(signature));
        assertTrue(status().path("checkout").isNull());
        Instant eventAt = deliverSignedEvent("captured");
        assertTiming("PAYMENT_CAPTURED", eventAt);
        queues.refresh();
        assertTrue(registry.get("payment.queue.backlog").tag("queue", "outbox").gauge().value() >= 1);
        assertEquals("SUCCESSFUL",status().path("paymentStatus").asString());
        assertEquals(200,callback(signature));
        assertCaptureSource("WEBHOOK");
        checkDelivery();
    }

    @Test void signedFailureSupportsReconciliationAndExplicitRetryWhenApiOmitsTime() throws Exception {
        assertEquals(201, send(PATH, id, request).getStatus());
        var failed = new PaymentEvidence(payment, order, 10242, "INR", PaymentStatus.FAILED, null);
        when(provider.fetchPayment(eq(payment), any())).thenReturn(failed);
        when(provider.listOrderPayments(eq(order), any())).thenReturn(List.of(failed));
        reconcile();
        assertFalse(status().path("retryAllowed").asBoolean());
        Instant eventAt = deliverSignedEvent("failed");
        assertTiming("PAYMENT_FAILED", eventAt);
        assertFalse(status().path("retryAllowed").asBoolean());
        reconcile();
        var state = status();
        assertTrue(state.path("retryAllowed").asBoolean());
        var body = Map.of("contributorId", request.contributorId(), "pricing", request.pricing(),
                "expiresAt", request.expiresAt(), "lastAppliedPaymentRevision", state.path("paymentRevision").longValue());
        assertEquals(200, send(PATH + "/by-order/" + id + "/retry", UUID.randomUUID(), body).getStatus());
    }

    private void assertTiming(String type, Instant expected) throws Exception {
        try (var connection = database.getConnection();
             var query = connection.prepareStatement("""
                     SELECT e.occurred_at, e.event_details->>'timeSource' FROM payment_events e
                     JOIN payment_orders p ON e.payment_order_id=p.id WHERE p.order_id=? AND e.event_type=?
                     """)) {
            query.setObject(1, id);
            query.setString(2, type);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(expected, rows.getTimestamp(1).toInstant());
                assertEquals("SIGNED_WEBHOOK_EVENT", rows.getString(2));
                assertFalse(rows.next());
            }
        }
    }

    private Instant deliverSignedEvent(String status) throws Exception {
        // Provider seconds must be after the PostgreSQL order creation instant.
        Thread.sleep(1050);
        long seconds = Instant.now().getEpochSecond();
        String raw = """
                {"entity":"event","event":"payment.%s","created_at":%d,"payload":{"payment":{"entity":{
                "entity":"payment","order_id":"%s","id":"%s","amount":10242,"currency":"INR",
                "created_at":1700000000,"status":"%s"}}}}
                """.formatted(status, seconds, order, payment, status);
        for (int delivery=0; delivery<2; delivery++) {
            var response = mvc.perform(post("/api/v1/webhooks/razorpay").contentType("application/json")
                    .header("X-Razorpay-Event-Id","evt_"+payment)
                    .header("X-Razorpay-Signature",sign("webhookFixture",raw)).content(raw)).andReturn().getResponse();
            assertEquals(200,response.getStatus());
        }
        try (var connection=database.getConnection(); var sql=connection.prepareStatement(
                "UPDATE webhook_events SET next_attempt_at=now()-interval '1 year' WHERE provider_event_id=?")) {
            sql.setString(1,"evt_"+payment);
            assertEquals(1,sql.executeUpdate());
        }
        queues.refresh();
        assertTrue(registry.get("payment.queue.backlog").tag("queue", "webhook").gauge().value() >= 1);
        webhookWorker.poll();
        return Instant.ofEpochSecond(seconds);
    }

    private void assertCaptureSource(String expected) throws Exception {
        try (var connection = database.getConnection();
             var query = connection.prepareStatement("SELECT transaction_source FROM financial_transactions WHERE order_id = ?")) {
            query.setObject(1, id);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(expected, rows.getString(1));
            }
        }
    }

    private void checkDelivery() throws Exception {
        List<String> deliveries = new java.util.concurrent.CopyOnWriteArrayList<>();
        server.createContext("/internal/v1/orders/payment-events", exchange -> {
            var event = mapper.readTree(exchange.getRequestBody().readAllBytes());
            boolean target = id.toString().equals(event.path("orderId").asString());
            if (target) deliveries.add(event.toString());
            boolean wrongAck = target && deliveries.size() == 1;
            byte[] reply = mapper.writeValueAsBytes(Map.of("success",true,"code","PAYMENT_EVENT_ALREADY_PROCESSED",
                    "data",Map.of("duplicate",true,"eventId",wrongAck ? UUID.randomUUID() : event.path("eventId"),"orderId",event.path("orderId"))));
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        });
        try (var connection=database.getConnection(); var sql=connection.prepareStatement(
                "SELECT status FROM outbox_events WHERE order_id=?")) {
            sql.setObject(1,id);
            boolean rescheduled = false;
            for (int count=0; count<40; count++) {
                orderDelivery.deliver();
                if (deliveries.size() == 1 && !rescheduled) {
                    try (var reschedule = connection.prepareStatement("""
                            UPDATE outbox_events SET next_attempt_at=now()-interval '1 minute'
                            WHERE order_id=? AND status='PENDING' AND attempt_count=1 AND next_attempt_at>now()
                            """)) {
                        reschedule.setObject(1,id);
                        assertEquals(1,reschedule.executeUpdate());
                        rescheduled = true;
                    }
                }
                try (var rows=sql.executeQuery()) {
                    assertTrue(rows.next());
                    if (rows.getString(1).equals("DELIVERED")) {
                        assertFalse(rows.next());
                        assertEquals(2,deliveries.size());
                        assertEquals(deliveries.get(0),deliveries.get(1));
                        return;
                    }
                }
            }
            fail("Missing Order acknowledgement");
        }
    }
}
