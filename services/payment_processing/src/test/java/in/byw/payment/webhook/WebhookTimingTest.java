package in.byw.payment.webhook;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WebhookTimingTest {
    private final Instant received = Instant.ofEpochSecond(120);
    private final PaymentEvidence capture = new PaymentEvidence("pay_1", "order_1", 100, "INR", PaymentStatus.CAPTURED, null);

    @Test void delayedEventKeepsItsOwnTimeAndCannotOverrideProviderTime() {
        var timing = new WebhookTiming("captured", 100, "INR", 100L, received);
        var confirmed = timing.confirm("payment.captured", capture);
        assertEquals(Instant.ofEpochSecond(100), confirmed.capturedAt());
        assertNull(confirmed.failedAt());
        var direct = new PaymentEvidence("pay_1", "order_1", 100, "INR", PaymentStatus.CAPTURED, received);
        assertSame(direct, timing.confirm("payment.captured", direct));
    }

    @Test void staleOrMismatchedEventsCannotSupplyCaptureTime() {
        var timing = new WebhookTiming("captured", 100, "INR", 100L, received);
        for (String type : new String[]{"payment.failed", "payment.authorized", "order.paid"}) {
            assertSame(capture, timing.confirm(type, capture));
        }
        for (var event : new WebhookTiming[]{
                new WebhookTiming("failed", 100, "INR", 100L, received),
                new WebhookTiming("captured", 101, "INR", 100L, received),
                new WebhookTiming("captured", 100, "USD", 100L, received),
                new WebhookTiming("captured", 100, "INR", 121L, received),
                new WebhookTiming("captured", 100, "INR", null, received)}) {
            assertSame(capture, event.confirm("payment.captured", capture));
        }
    }
}
