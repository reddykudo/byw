package in.byw.payment.webhook;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WebhookTimingTest {
    private final Instant received = Instant.ofEpochSecond(120);
    private final PaymentEvidence capture = new PaymentEvidence("pay_1", "order_1", 100, "INR", PaymentStatus.CAPTURED, null);

    @Test void signedCaptureJustAcrossTheSecondBoundaryKeepsItsExactTime() {
        var receipt = Instant.parse("2026-12-24T00:18:50.936275Z");
        var timing = new WebhookTiming("captured", 100, "INR", 1798071531L, receipt);
        assertSame(capture, timing.confirm("payment.captured", capture, 0));
        var confirmed = timing.confirm("payment.captured", capture, 2);
        assertEquals(Instant.parse("2026-12-24T00:18:51Z"), confirmed.capturedAt());
        assertEquals(PaymentEvidence.TimeSource.SIGNED_WEBHOOK_EVENT, confirmed.timeSource());
    }

    @Test void failureAcceptsTheConfiguredBoundaryButRejectsOneNanosecondBeyondIt() {
        var failed = new PaymentEvidence("pay_1", "order_1", 100, "INR", PaymentStatus.FAILED, null);
        var boundary = new WebhookTiming("failed", 100, "INR", 125L, received);
        var beyond = new WebhookTiming("failed", 100, "INR", 125L, received.minusNanos(1));
        assertEquals(Instant.ofEpochSecond(125), boundary.confirm("payment.failed", failed, 5).failedAt());
        assertSame(failed, beyond.confirm("payment.failed", failed, 5));
        assertSame(failed, boundary.confirm("payment.failed", failed, 2));
    }

    @Test void delayedEventKeepsItsOwnTimeAndCannotOverrideProviderTime() {
        var timing = new WebhookTiming("captured", 100, "INR", 100L, received);
        var confirmed = timing.confirm("payment.captured", capture, 2);
        assertEquals(Instant.ofEpochSecond(100), confirmed.capturedAt());
        assertNull(confirmed.failedAt());
        var direct = new PaymentEvidence("pay_1", "order_1", 100, "INR", PaymentStatus.CAPTURED, received);
        assertSame(direct, timing.confirm("payment.captured", direct, 2));
    }

    @Test void staleOrMismatchedEventsCannotSupplyCaptureTime() {
        var timing = new WebhookTiming("captured", 100, "INR", 100L, received);
        for (String type : new String[]{"payment.failed", "payment.authorized", "order.paid"}) {
            assertSame(capture, timing.confirm(type, capture, 2));
        }
        for (var event : new WebhookTiming[]{
                new WebhookTiming("failed", 100, "INR", 100L, received),
                new WebhookTiming("captured", 101, "INR", 100L, received),
                new WebhookTiming("captured", 100, "USD", 100L, received),
                new WebhookTiming("captured", 100, "INR", 123L, received),
                new WebhookTiming("captured", 100, "INR", null, received)}) {
            assertSame(capture, event.confirm("payment.captured", capture, 2));
        }
    }
}
