package in.byw.payment.webhook;
import in.byw.payment.application.PaymentFailure;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import in.byw.payment.provider.razorpay.RazorpaySignatures;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebhookReceiverTest {
    private static final String BODY = """
            {"entity":"event","event":"payment.captured","payload":{"payment":{"entity":{
            "entity":"payment","id":"pay_fixture","order_id":"order_fixture","amount":10242,
            "currency":"INR","status":"captured","email":"must-not-store","notes":{"private":true}}}}}
            """;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final RazorpaySignatures signatures = new RazorpaySignatures(new MockEnvironment()
            .withProperty("RAZORPAY_KEY_SECRET", "test-only-checkout")
            .withProperty("RAZORPAY_WEBHOOK_SECRET", "test-only-webhook"));
    private final WebhookInbox inbox = mock(WebhookInbox.class);
    private final WebhookReceiver receiver = new WebhookReceiver(signatures, mapper, inbox);

    private MockHttpServletRequest signed(String body) throws Exception {
        var request = new MockHttpServletRequest();
        byte[] raw = body.getBytes(StandardCharsets.UTF_8);
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-only-webhook".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        request.addHeader("X-Razorpay-Signature", HexFormat.of().formatHex(mac.doFinal(raw)));
        request.setContent(raw);
        request.setAttribute("X-Request-ID", "request");
        return request;
    }

    @Test
    void authenticatesBeforeParsingOrPersisting() throws Exception {
        var parser = mock(JsonMapper.class);
        var controller = new WebhookController(new WebhookReceiver(signatures, parser, inbox));
        var request = signed(BODY);
        request.setContent(BODY.strip().getBytes(StandardCharsets.UTF_8));
        assertEquals(PaymentFailure.Reason.INVALID_REQUEST, assertThrows(PaymentFailure.class, () -> controller.receive(request)).reason());
        verifyNoInteractions(parser, inbox);
    }

    @Test
    void normalizesAllowlistedFieldsAndUsesStableFallbackId() throws Exception {
        var controller = new WebhookController(receiver);
        controller.receive(signed(BODY));
        controller.receive(signed(BODY));
        var events = ArgumentCaptor.forClass(WebhookInbox.Event.class);
        var ids = ArgumentCaptor.forClass(String.class);
        verify(inbox, times(2)).receive(ids.capture(), events.capture(), eq("request"));
        assertEquals(ids.getAllValues().getFirst(), ids.getAllValues().getLast());
        assertTrue(ids.getValue().matches("sha256:[a-f0-9]{64}"));
        String json = mapper.writeValueAsString(events.getValue());
        assertFalse(json.contains("must-not-store"));
        assertFalse(json.contains("notes"));
        assertEquals("pay_fixture", events.getValue().providerPaymentId());
    }

    @Test
    void keepsSignedEnvelopeTimeSeparateFromPaymentCreation() throws Exception {
        var controller = new WebhookController(receiver);
        String nested = BODY.replace("\"amount\":", "\"created_at\":1700000000,\"amount\":");
        controller.receive(signed(nested));
        controller.receive(signed(nested.replaceFirst("\\{", "{\"created_at\":1700000050,")));
        controller.receive(signed(nested.replaceFirst("\\{", "{\"created_at\":1.5,")));
        var events = ArgumentCaptor.forClass(WebhookInbox.Event.class);
        verify(inbox, times(3)).receive(anyString(), events.capture(), eq("request"));
        assertNull(events.getAllValues().get(0).eventCreatedAtSeconds());
        assertEquals(1700000050L, events.getAllValues().get(1).eventCreatedAtSeconds());
        assertNull(events.getAllValues().get(2).eventCreatedAtSeconds());
    }

    @Test
    void rejectsDuplicateHeadersOversizedAndMalformedPayloads() throws Exception {
        var controller = new WebhookController(receiver);
        var request = signed(BODY);
        request.addHeader("X-Razorpay-Signature", "invalid");
        assertThrows(ResponseStatusException.class, () -> controller.receive(request));
        assertEquals(413, assertThrows(ResponseStatusException.class,
                () -> controller.receive(signed(" ".repeat(262145)))).getStatusCode().value());
        assertThrows(PaymentFailure.class, () -> controller.receive(signed(BODY.replace("10242", "1.5"))));
        verifyNoInteractions(inbox);
    }

    @Test
    void databaseFailureDoesNotAcknowledgeDelivery() throws Exception {
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenThrow(new SQLException());
        var controller = new WebhookController(new WebhookReceiver(signatures, mapper, new WebhookInbox(database, mapper)));
        assertEquals(PaymentFailure.Reason.SERVICE_UNAVAILABLE, assertThrows(PaymentFailure.class,
                () -> controller.receive(signed(BODY))).reason());
    }
}
