package in.byw.payment.attempt;

import in.byw.payment.provider.PaymentProvider.GatewayCharges;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeeAdjustmentTest {
    @Test
    void firstKnownTotalsIncludeVerifiedZero() {
        assertEquals(new FeeAdjustment(205L, 0L),
                FeeAdjustment.between(GatewayCharges.UNKNOWN, new GatewayCharges(205L, 0L)));
    }

    @Test
    void usesSignedDifferencesAgainstActualsIndependently() {
        var previous = new GatewayCharges(205L, 37L);
        assertEquals(new FeeAdjustment(-5L, 1L), FeeAdjustment.between(previous, new GatewayCharges(200L, 38L)));
        assertEquals(new FeeAdjustment(null, -37L), FeeAdjustment.between(previous, new GatewayCharges(null, 0L)));
        assertEquals(new FeeAdjustment(200L, null),
                FeeAdjustment.between(new GatewayCharges(null, 37L), new GatewayCharges(200L, 37L)));
    }

    @Test
    void missingOrReplayedEvidenceAddsNothing() {
        var previous = new GatewayCharges(205L, 37L);
        assertTrue(FeeAdjustment.between(previous, previous).empty());
        assertTrue(FeeAdjustment.between(previous, GatewayCharges.UNKNOWN).empty());
    }

    @Test
    void preservesBigintRangeAndRejectsNegativeProviderTotals() {
        assertEquals(-Long.MAX_VALUE, FeeAdjustment.between(new GatewayCharges(Long.MAX_VALUE, null),
                new GatewayCharges(0L, null)).fee());
        assertThrows(IllegalArgumentException.class, () -> new GatewayCharges(-1L, null));
        assertThrows(IllegalArgumentException.class, () -> new GatewayCharges(null, -1L));
    }
}
