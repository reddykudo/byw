package in.byw.order.creation.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentDecision(String status, boolean bindPayment, boolean showCheckout, boolean processing) {
    public record LockedOrder(UUID paymentOrderId, long revision, String status, Instant expiresAt) {}

    public static PaymentDecision decide(LockedOrder order, long revision, boolean hasCheckout,
                                         boolean unknown, Instant now) {
        boolean stale = revision < order.revision()
                || (revision == order.revision() && order.paymentOrderId() != null
                    && order.status().equals("CREATED") && hasCheckout);
        boolean ready = !stale && hasCheckout && order.status().equals("CREATED") && now.isBefore(order.expiresAt());
        boolean processing = !order.status().equals("SUCCESSFUL") && (stale || unknown);
        return new PaymentDecision(ready ? "PAYMENT_PENDING" : order.status(), !stale, ready, processing);
    }
}
