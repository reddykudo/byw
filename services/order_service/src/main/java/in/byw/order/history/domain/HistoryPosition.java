package in.byw.order.history.domain;

import java.time.Instant;
import java.util.UUID;

public record HistoryPosition(Instant completedAt, UUID orderId) {
    public boolean follows(HistoryPosition previous) {
        if (previous == null) return true;
        int byTime = completedAt.compareTo(previous.completedAt);
        if (byTime != 0) return byTime < 0;
        // PostgreSQL sorts UUID bytes unsigned. Java UUID.compareTo uses signed halves.
        int high = Long.compareUnsigned(orderId.getMostSignificantBits(), previous.orderId.getMostSignificantBits());
        if (high != 0) return high < 0;
        return Long.compareUnsigned(orderId.getLeastSignificantBits(), previous.orderId.getLeastSignificantBits()) < 0;
    }
}
