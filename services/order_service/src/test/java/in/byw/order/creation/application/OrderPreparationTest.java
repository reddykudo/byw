package in.byw.order.creation.application;

import in.byw.order.creation.domain.CreateOrderRequest.Appreciator;
import in.byw.order.creation.domain.CreateOrderRequest.Consent;
import in.byw.order.creation.domain.CreateOrderRequest.Pricing;
import in.byw.order.creation.domain.CreateOrderRequest;
import in.byw.order.privacy.FieldEncryption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OrderPreparationTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-15T00:00:00Z"), ZoneOffset.UTC);
    private final FieldEncryption encryption = new FieldEncryption(1, Map.of(1, new byte[32]));
    private final OrderPreparation preparation = new OrderPreparation(clock, encryption::encrypt);
    private final Pricing pricing = new Pricing(10000, 205, 37, 10242, "INR");
    private final UUID item = UUID.randomUUID();
    private final UUID order = UUID.randomUUID();

    @Test
    void keepsSharingAndMessagingIndependentAndNeverLogsDetails() {
        for (boolean sharing : new boolean[]{false, true}) {
            for (boolean messaging : new boolean[]{false, true}) {
                var person = new Appreciator(" Sample ", "+919876543210", " धन्यवाद ");
                var request = new CreateOrderRequest("creator01", item, pricing, person, new Consent(sharing, messaging));
                var details = preparation.encryptDetails(order, request).orElseThrow();
                assertEquals(sharing, details.sharingConsent());
                assertEquals(messaging, details.whatsappConsent());
                assertEquals("v1", details.consentVersion());
                assertEquals("Sample", encryption.decrypt(order, "name", details.name()));
                assertEquals(person.phone(), encryption.decrypt(order, "phone", details.phone()));
                assertEquals("धन्यवाद", encryption.decrypt(order, "message", details.message()));
                assertFalse(request.toString().contains(person.phone()));
                assertFalse(person.toString().contains(person.name()));
            }
        }
    }

    @Test
    void missingDetailsAndBlankFieldsRemainAnonymous() {
        var request = new CreateOrderRequest("creator01", item, pricing, new Appreciator(" ", null, ""), null);
        assertFalse(request.consent().sharingConsent());
        assertFalse(request.consent().whatsappConsent());
        assertTrue(preparation.encryptDetails(order, request).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new CreateOrderRequest("creator01", item, pricing,
                null, new Consent(false, true)));
        assertThrows(IllegalArgumentException.class, () -> new Appreciator(null, "+915123456789", null));
    }

    @Test
    void countsCodePointsAndRejectsMalformedUnicode() {
        assertDoesNotThrow(() -> new Appreciator("🌻".repeat(50), null, "🌻".repeat(250)));
        assertThrows(IllegalArgumentException.class, () -> new Appreciator("🌻".repeat(51), null, null));
        assertThrows(IllegalArgumentException.class, () -> new Appreciator(null, null, "🌻".repeat(251)));
        assertThrows(IllegalArgumentException.class, () -> new Appreciator(null, null, "\ud800"));
    }

    @Test
    void requiresReconfirmationForDecreasesAndRedistributedFees() {
        var request = new CreateOrderRequest("creator01", item, pricing, null, null);
        for (var current : new Pricing[]{new Pricing(9900, 205, 37, 10142, "INR"),
                new Pricing(10000, 204, 38, 10242, "INR")}) {
            var failure = assertThrows(OrderPreparation.PriceChanged.class, () -> preparation.snapshot(request, current, 1000));
            assertEquals(current, failure.latest());
        }
    }

    @Test
    void roundsHalfUpOnlyOnItemPriceAndFreezesDeadline() {
        var small = new Pricing(100, 200, 30, 330, "INR");
        var request = new CreateOrderRequest("creator01", item, small, null, null);
        var snapshot = preparation.snapshot(request, small, 50);
        assertEquals(1, snapshot.commissionAmountInPaise());
        assertEquals(99, snapshot.contributorEntitlementInPaise());
        assertEquals(clock.instant(), snapshot.createdAt());
        assertEquals(clock.instant().plus(Duration.ofMinutes(30)), snapshot.expiresAt());
        assertThrows(IllegalStateException.class, () -> preparation.snapshot(request, small, 2001));
    }

    @Test
    void avoidsOverflowOnBigintBoundary() {
        long maximum = Long.MAX_VALUE - 7;
        var large = new Pricing(maximum, 0, 0, maximum, "INR");
        var request = new CreateOrderRequest("creator01", item, large, null, null);
        assertEquals(maximum / 5, preparation.snapshot(request, large, 2000).commissionAmountInPaise());
        assertThrows(ArithmeticException.class, () -> new Pricing(maximum, 10, 0, 2, "INR"));
    }
}
