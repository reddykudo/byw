package in.byw.order.creation.domain;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PaymentDecisionTest {
    private final Instant expiry = Instant.parse("2026-12-15T01:00:00Z");
    private final PaymentDecision.LockedOrder created = new PaymentDecision.LockedOrder(null, 3, "CREATED", expiry);

    @Test
    void onlyOffersCheckoutBeforeExpiry() {
        assertEquals(new PaymentDecision("PAYMENT_PENDING", true, true, false),
                PaymentDecision.decide(created, 3, true, false, expiry.minusSeconds(1)));
        assertEquals(new PaymentDecision("CREATED", true, false, false),
                PaymentDecision.decide(created, 3, true, false, expiry));
    }

    @Test
    void staleRevisionCannotBindOrIssueCheckout() {
        assertEquals(new PaymentDecision("CREATED", false, false, true),
                PaymentDecision.decide(created, 2, true, false, expiry.minusSeconds(1)));
    }

    @Test
    void concurrentSuccessWinsOverStaleOrUnknownResponse() {
        var successful = new PaymentDecision.LockedOrder(null, 4, "SUCCESSFUL", expiry);
        assertEquals(new PaymentDecision("SUCCESSFUL", false, false, false),
                PaymentDecision.decide(successful, 3, true, false, expiry));
        assertEquals(new PaymentDecision("SUCCESSFUL", true, false, false),
                PaymentDecision.decide(successful, 5, false, true, expiry));
    }
}
