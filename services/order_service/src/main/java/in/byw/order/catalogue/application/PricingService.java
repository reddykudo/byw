package in.byw.order.catalogue.application;

import in.byw.order.catalogue.domain.AppreciationItem;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public class PricingService {
    public record Item(UUID id, String name, String icon, long priceInPaise, boolean active, long version) {}
    public record Rate(UUID id, int commissionRateBps, Instant effectiveFrom, Instant effectiveUntil) {}
    public record Pricing(List<Item> items, List<Rate> commissions) {}
    public record Change(UUID id) {}
    public record ItemInput(String name, String icon, Long priceInPaise, Boolean active, Long version, String reason) {
        @Override public String toString() { return "ItemInput[redacted]"; }
    }
    public record RateInput(UUID expectedId, Integer commissionRateBps, String reason) {
        @Override public String toString() { return "RateInput[redacted]"; }
    }
    public interface Store {
        Pricing read();
        UUID save(UUID itemId, ItemInput input);
        UUID replace(RateInput input);
    }
    public static class Invalid extends RuntimeException {}
    public static class Conflict extends RuntimeException {}
    public static class Unavailable extends RuntimeException {}

    private final Store store;

    public PricingService(Store store) {
        this.store = store;
    }

    public Pricing read() { return store.read(); }

    public Change save(UUID itemId, ItemInput input) {
        if (input == null || input.active() == null || input.priceInPaise() == null
                || (itemId == null) != (input.version() == null)
                || input.version() != null && input.version() < 0) throw new Invalid();
        validateReason(input.reason());
        UUID id = itemId == null ? UUID.randomUUID() : itemId;
        try {
            new AppreciationItem(id, input.name(), input.icon(), input.priceInPaise());
        } catch (IllegalStateException invalid) {
            throw new Invalid();
        }
        if (input.name().codePoints().anyMatch(Character::isISOControl)) throw new Invalid();
        return new Change(store.save(id, input));
    }

    public Change replace(RateInput input) {
        if (input == null || input.commissionRateBps() == null || input.commissionRateBps() < 0
                || input.commissionRateBps() > 2000) throw new Invalid();
        validateReason(input.reason());
        return new Change(store.replace(input));
    }

    private void validateReason(String reason) {
        if (reason == null || reason.isBlank() || reason.length() > 300
                || reason.codePoints().anyMatch(Character::isISOControl)) throw new Invalid();
    }
}
