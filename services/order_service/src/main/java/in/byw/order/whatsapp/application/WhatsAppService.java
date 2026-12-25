package in.byw.order.whatsapp.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import static in.byw.order.whatsapp.application.NotificationStore.*;

public final class WhatsAppService {
    private final NotificationStore jobs;
    private final WhatsAppSender sender;
    private final BiFunction<UUID, byte[], String> decryptPhone;
    private final Clock clock;
    private final Duration lease;
    private final List<Duration> delays;
    private final Consumer<String> step;

    public WhatsAppService(NotificationStore jobs, WhatsAppSender sender,
                           BiFunction<UUID, byte[], String> decryptPhone, Clock clock,
                           Duration lease, List<Duration> delays, Consumer<String> step) {
        if (lease.compareTo(Duration.ofSeconds(10)) < 0 || delays.size() > 2
                || delays.stream().anyMatch(delay -> !delay.isPositive())) {
            throw new IllegalArgumentException("Invalid WhatsApp retry or lease settings");
        }
        this.jobs = jobs;
        this.sender = sender;
        this.decryptPhone = decryptPhone;
        this.clock = clock;
        this.lease = lease;
        this.delays = List.copyOf(delays);
        this.step = step;
    }

    public void runOnce() {
        if (jobs.expire(clock.instant()) > 0) step.accept("leaseExpired");
        Instant now = clock.instant();
        jobs.claim(now, now.plus(lease)).ifPresent(this::process);
    }

    private void process(Job job) {
        step.accept("claimed");
        if (job.attempt() > delays.size() + 1) {
            finish(job, Status.FAILED, null, null, "ATTEMPTS_EXHAUSTED");
            return;
        }
        // Read only the consented phone for a successful order, again on each retry.
        var recipient = jobs.recipient(job, clock.instant());
        if (recipient.isEmpty()) {
            finish(job, Status.FAILED, null, null, "NOT_ELIGIBLE");
            return;
        }
        step.accept("consentChecked");
        String phone;
        try {
            phone = decryptPhone.apply(job.orderId(), recipient.get().encryptedPhone());
        } catch (RuntimeException invalid) {
            finish(job, Status.FAILED, null, null, "PHONE_UNAVAILABLE");
            return;
        }
        if (phone == null || !phone.matches("[+]91[6-9][0-9]{9}")) {
            finish(job, Status.FAILED, null, null, "INVALID_PHONE");
            return;
        }
        if (!clock.instant().isBefore(job.lockedUntil())) {
            step.accept("staleLease");
            return;
        }

        step.accept("sending");
        WhatsAppSender.Result result;
        try {
            result = sender.send(phone, recipient.get().totalPaidInPaise(), job.id());
        } catch (RuntimeException uncertain) {
            finish(job, Status.UNKNOWN, null, null, "SEND_UNCERTAIN");
            return;
        }
        switch (result.outcome()) {
            case ACCEPTED -> finish(job, Status.SENT, null, result.messageId(), null);
            case UNKNOWN -> finish(job, Status.UNKNOWN, null, null, "SEND_UNCERTAIN");
            case REJECTED -> finish(job, Status.FAILED, null, null, "PROVIDER_REJECTED");
            case SAFE_RETRY -> {
                if (job.attempt() > delays.size()) {
                    finish(job, Status.FAILED, null, null, "ATTEMPTS_EXHAUSTED");
                } else {
                    Instant next = clock.instant().plus(delays.get(job.attempt() - 1));
                    finish(job, Status.PENDING, next, null, "SAFE_RETRY");
                }
            }
        }
    }

    private void finish(Job job, Status status, Instant next, String messageId, String code) {
        boolean updated = jobs.finish(job, clock.instant(), status, next, messageId, code);
        step.accept(updated ? status.name() : "staleLease");
    }
}
