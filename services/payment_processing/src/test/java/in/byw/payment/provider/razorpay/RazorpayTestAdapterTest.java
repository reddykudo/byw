package in.byw.payment.provider.razorpay;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import in.byw.payment.api.RequestDeadline;
import in.byw.payment.provider.PaymentProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RazorpayTestAdapterTest {
    private static final String ORDER = """
            {"id":"order_abc","entity":"order","status":"created","amount":10242,"currency":"INR",
             "receipt":"550e8400-e29b-41d4-a716-446655440002","extra":true}
            """;
    private static final String PAYMENT = """
            {"id":"pay_abc","entity":"payment","order_id":"order_abc","amount":10242,"currency":"INR",
             "captured":true,"status":"captured","created_at":1701688721}
            """;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final HttpClient http = mock(HttpClient.class);
    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("RAZORPAY_KEY_ID", "rzp_test_fixture")
            .withProperty("RAZORPAY_KEY_SECRET", "fixture");
    private final RazorpayTestAdapter adapter = new RazorpayTestAdapter(environment, mapper, http);
    private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(15));
    private final PaymentProvider.OrderRequest request = new PaymentProvider.OrderRequest(
            UUID.fromString("550e8400-e29b-41d4-a716-446655440002"), 10242, "INR");

    @SuppressWarnings("unchecked")
    private void respond(int status, String body) throws Exception {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("application/json")),
                (name, value) -> true));
        when(response.body()).thenReturn(body.getBytes(StandardCharsets.UTF_8));
        when(http.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }

    @Test
    void recoversOnlyAnExactUniqueReceipt() throws Exception {
        String collection = "{\"entity\":\"collection\",\"count\":1,\"items\":[" + ORDER + "]}";
        respond(200, collection);
        assertTrue(adapter.findByReceipt(request.orderId(), deadline).matches(request));
        assertThrows(PaymentProvider.EvidenceUnavailable.class,
                () -> adapter.findByReceipt(UUID.randomUUID(), deadline));
        respond(200, "{\"entity\":\"collection\",\"count\":2,\"items\":[" + ORDER + "," + ORDER + "]}");
        assertThrows(PaymentProvider.EvidenceUnavailable.class,
                () -> adapter.findByReceipt(request.orderId(), deadline));
    }

    @Test
    void createsOnlyOnFixedHttpsEndpoint() throws Exception {
        respond(200, ORDER);
        assertTrue(adapter.createOrder(request, deadline).matches(request));
        var captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(captor.capture(), any());
        var sent = captor.getValue();
        assertEquals("https://api.razorpay.com/v1/orders", sent.uri().toString());
        assertEquals("POST", sent.method());
        assertTrue(sent.headers().firstValue("Authorization").orElseThrow().startsWith("Basic "));
        assertTrue(sent.timeout().orElseThrow().compareTo(Duration.ofSeconds(10)) <= 0);
    }

    @Test
    void timeoutNeverRetriesThePost() throws Exception {
        when(http.send(any(), any())).thenThrow(new HttpTimeoutException("timeout"));
        assertThrows(PaymentProvider.CreationUnknown.class, () -> adapter.createOrder(request, deadline));
        verify(http, times(1)).send(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"10242", "INR", "order_abc", "created", "550e8400", "entity"})
    void invalidProviderResponsesRemainAmbiguous(String field) throws Exception {
        respond(200, ORDER.replace(field, "0"));
        assertThrows(PaymentProvider.CreationUnknown.class, () -> adapter.createOrder(request, deadline));
        verify(http, times(1)).send(any(), any());
    }

    @Test
    void validatesFetchAndNeverUsesCreationTimestampAsCaptureTime() throws Exception {
        respond(200, ORDER);
        assertTrue(adapter.fetchOrder("order_abc", deadline).matches(request));
        respond(200, PAYMENT);
        var payment = adapter.fetchPayment("pay_abc", deadline);
        assertEquals(PaymentProvider.PaymentStatus.CAPTURED, payment.status());
        assertNull(payment.capturedAt());
        respond(200, "{\"entity\":\"collection\",\"count\":1,\"items\":[" + PAYMENT + "]}");
        assertEquals(List.of(payment), adapter.listOrderPayments("order_abc", deadline));
        assertThrows(PaymentProvider.EvidenceUnavailable.class, () -> adapter.listOrderPayments("order_other", deadline));
    }

    @Test
    void paymentCreationIsNotFailureTime() throws Exception {
        respond(200, PAYMENT.replace("\"captured\":true", "\"captured\":false")
                .replace("\"status\":\"captured\"", "\"status\":\"failed\""));
        var payment = adapter.fetchPayment("pay_abc", deadline);
        assertEquals(PaymentProvider.PaymentStatus.FAILED, payment.status());
        assertNull(payment.failedAt());
        assertNull(payment.capturedAt());
    }

    @Test
    void rejectsInconsistentCaptureAndInvalidPaths() throws Exception {
        assertThrows(PaymentProvider.EvidenceUnavailable.class, () -> adapter.fetchPayment("pay_../orders", deadline));
        verifyNoInteractions(http);
        respond(200, PAYMENT.replace("true", "false"));
        assertThrows(PaymentProvider.EvidenceUnavailable.class, () -> adapter.fetchPayment("pay_abc", deadline));
    }

    @Test
    void disablesProductionAndNonTestKeys() {
        environment.setActiveProfiles("production");
        assertThrows(IllegalStateException.class, () -> new RazorpayTestAdapter(environment, mapper, http));
        environment.setActiveProfiles("sandbox");
        environment.setProperty("RAZORPAY_KEY_ID", "not-a-test-key");
        assertThrows(IllegalStateException.class, () -> new RazorpayTestAdapter(environment, mapper, http));
        verifyNoInteractions(http);
    }

    @Test
    void separatesInclusiveFeeFromGstAndPreservesUnknowns() throws Exception {
        respond(200, PAYMENT.replace("1701688721", "1701688721,\"fee\":242,\"tax\":37"));
        assertEquals(new PaymentProvider.GatewayCharges(205L, 37L),
                adapter.fetchPayment("pay_abc", deadline).charges());
        respond(200, PAYMENT.replace("1701688721", "1701688721,\"fee\":242,\"tax\":null"));
        assertFalse(adapter.fetchPayment("pay_abc", deadline).charges().known());
        respond(200, PAYMENT.replace("1701688721", "1701688721,\"fee\":null,\"tax\":0"));
        assertEquals(new PaymentProvider.GatewayCharges(null, 0L),
                adapter.fetchPayment("pay_abc", deadline).charges());
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "1.5", "214", "\"1\""})
    void rejectsInvalidTaxEvidence(String value) throws Exception {
        respond(200, PAYMENT.replace("1701688721", "1701688721,\"fee\":200,\"tax\":" + value));
        assertThrows(PaymentProvider.EvidenceUnavailable.class, () -> adapter.fetchPayment("pay_abc", deadline));
    }
}
