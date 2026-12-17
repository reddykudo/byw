package in.byw.order.history.domain;

import java.time.Instant;
import java.util.UUID;

public record SuccessfulOrder(UUID orderId, UUID contributorId, String itemName, long amountInPaise,
                              String status, String currency, UUID successfulPaymentId, Instant createdAt,
                              Instant completedAt, boolean sharingConsent, byte[] name, byte[] phone, byte[] message) {
    public HistoryPosition position() {
        return new HistoryPosition(completedAt, orderId);
    }

    public void validate(UUID owner) {
        if (!owner.equals(contributorId) || !uuidV4(orderId) || !uuidV4(successfulPaymentId)
                || !"SUCCESSFUL".equals(status) || !"INR".equals(currency)
                || amountInPaise <= 0 || amountInPaise % 100 != 0
                || itemName == null || itemName.isBlank() || itemName.codePointCount(0, itemName.length()) > 25
                || createdAt == null || completedAt == null || completedAt.isBefore(createdAt)) {
            throw new IllegalStateException("Invalid historical order");
        }
    }

    private boolean uuidV4(UUID value) {
        return value != null && value.version() == 4 && value.variant() == 2;
    }

    @Override public String toString() { return "SuccessfulOrder[redacted]"; }
}
