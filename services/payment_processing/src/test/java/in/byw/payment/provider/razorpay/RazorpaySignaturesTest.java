package in.byw.payment.provider.razorpay;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.junit.jupiter.api.Assertions.*;

class RazorpaySignaturesTest {
    private final MockEnvironment environment = new MockEnvironment()
            .withProperty("RAZORPAY_KEY_SECRET", "test-only-checkout")
            .withProperty("RAZORPAY_WEBHOOK_SECRET", "test-only-webhook");
    private final RazorpaySignatures signatures = new RazorpaySignatures(environment);

    @Test
    void bindsSignatureToStoredOrderAndPaymentIds() {
        String signature = "50655afa94a10c71ac070813368c58f2005c79e9430a74f50f8d21efbeccf324";
        assertTrue(signatures.verifyCheckout("order_example", "pay_example", signature));
        assertFalse(signatures.verifyCheckout("order_other", "pay_example", signature));
        assertFalse(signatures.verifyCheckout("order_example", "pay_other", signature));
        assertFalse(signatures.verifyCheckout("order_example", "pay_example", " " + signature));
        assertFalse(signatures.verifyCheckout("order_example", "pay_example", null));
    }

    @Test
    void verifiesExactRawWebhookBytes() {
        String signature = "2458898f331f85a7cd87d14bcebe9e1e15f6029cbdd52a3f0e90794e44888684";
        String raw = "{ \"event\": \"payment.captured\" }";
        assertTrue(signatures.verifyWebhook(raw.getBytes(StandardCharsets.UTF_8), signature));
        assertFalse(signatures.verifyWebhook(raw.replace(" ", "").getBytes(StandardCharsets.UTF_8), signature));
    }

    @Test
    void missingWebhookSecretNeverFallsBackToCheckoutSecret() {
        var missing = new RazorpaySignatures(environment.withProperty("RAZORPAY_WEBHOOK_SECRET", ""));
        assertThrows(IllegalStateException.class, () -> missing.verifyWebhook(new byte[0], ""));
        environment.setProperty("RAZORPAY_WEBHOOK_SECRET", "test-only-checkout");
        assertThrows(IllegalStateException.class, () -> new RazorpaySignatures(environment));
    }
}
