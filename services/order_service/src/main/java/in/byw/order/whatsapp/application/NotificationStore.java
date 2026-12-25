package in.byw.order.whatsapp.application;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface NotificationStore {
    record Job(UUID id, UUID orderId, int attempt, long version, Instant lockedUntil) {}
    record Recipient(byte[] encryptedPhone, long totalPaidInPaise) {}
    enum Status { PENDING, SENT, FAILED, UNKNOWN }

    int expire(Instant now);
    Optional<Job> claim(Instant now, Instant lockedUntil);
    Optional<Recipient> recipient(Job job, Instant now);
    boolean finish(Job job, Instant now, Status status, Instant nextAttempt, String messageId, String errorCode);
}
