package in.byw.order.creation.application;

import in.byw.order.creation.domain.CreateOrderRequest;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public class OrderPreparation {
    public interface Encryptor {
        byte[] encrypt(UUID orderId, String field, String value);
    }

    private final Clock clock;
    private final Encryptor encryption;

    public OrderPreparation(Clock clock, Encryptor encryption) {
        this.clock = clock;
        this.encryption = encryption;
    }

    public record Details(byte[] name, byte[] phone, byte[] message,
                          boolean sharingConsent, boolean whatsappConsent, String consentVersion) {}

    public record Snapshot(CreateOrderRequest.Pricing pricing, int commissionRateBps,
                           long commissionAmountInPaise, long contributorEntitlementInPaise,
                           Instant createdAt, Instant expiresAt) {}

    public Optional<Details> encryptDetails(UUID orderId, CreateOrderRequest request) {
        var person = request.appreciator();
        if (person == null || (person.name() == null && person.phone() == null && person.message() == null)) {
            return Optional.empty();
        }
        var consent = request.consent();
        return Optional.of(new Details(encrypt(orderId, "name", person.name()),
                encrypt(orderId, "phone", person.phone()), encrypt(orderId, "message", person.message()),
                consent.sharingConsent(), consent.whatsappConsent(), "v1"));
    }

    private byte[] encrypt(UUID orderId, String field, String value) {
        return value == null ? null : encryption.encrypt(orderId, field, value);
    }

    public Snapshot snapshot(CreateOrderRequest request, CreateOrderRequest.Pricing authoritative,
                             int commissionRateBps) {
        if (!request.confirmedPricing().equals(authoritative)) {
            throw new PriceChanged(authoritative);
        }
        if (commissionRateBps < 0 || commissionRateBps > 2000) {
            throw new IllegalStateException("Invalid commission configuration");
        }
        long price = authoritative.priceInPaise();
        long commission = BigDecimal.valueOf(price).multiply(BigDecimal.valueOf(commissionRateBps, 4))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
        Instant createdAt = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        return new Snapshot(authoritative, commissionRateBps, commission, price - commission,
                createdAt, createdAt.plus(Duration.ofMinutes(30)));
    }

    public static final class PriceChanged extends RuntimeException {
        private final CreateOrderRequest.Pricing latest;

        PriceChanged(CreateOrderRequest.Pricing latest) {
            this.latest = latest;
        }

        public CreateOrderRequest.Pricing latest() {
            return latest;
        }
    }
}
