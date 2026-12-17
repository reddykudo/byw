package in.byw.order.lifecycle.configuration;

import in.byw.order.api.RequestDeadline;
import in.byw.order.lifecycle.application.*;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.context.annotation.Profile;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@ConditionalOnProperty(name = "order.recovery.enabled", matchIfMissing = true)
@Component
@Profile("sandbox & razorpay-test")
class RecoveryScheduler {
    private static final UUID START = new UUID(0, 0);
    private UUID staleCursor = START;
    private UUID expiryCursor = START;
    private final LifecycleStore store;
    private final RecoveryService service;
    private final Clock clock;
    private final LifecycleLog log;

    RecoveryScheduler(LifecycleStore store, RecoveryService service, Clock clock, LifecycleLog log) {
        this.store = store;
        this.service = service;
        this.clock = clock;
        this.log = log;
    }

    @Scheduled(fixedRate = 60000)
    void recover() {
        long started = System.nanoTime();
        var batch = store.stale(clock.instant().minusSeconds(300), staleCursor);
        for (var reservation : batch) {
            String requestId = UUID.randomUUID().toString();
            try (var ignored = MDC.putCloseable("requestId", requestId);
                 var reference = MDC.putCloseable("reservationId", reservation.id().toString())) {
                service.recover(reservation, requestId, new RequestDeadline(Duration.ofSeconds(15)));
            } catch (RuntimeException deferred) {
                log.record("recovery", "deferred");
            }
            staleCursor = reservation.id();
            if (System.nanoTime() - started >= Duration.ofSeconds(15).toNanos()) return;
        }
        if (batch.size() < 50) staleCursor = START;
    }

    @Scheduled(fixedRate = 60000)
    void expire() {
        long started = System.nanoTime();
        var batch = store.due(clock.instant(), expiryCursor);
        for (UUID orderId : batch) {
            String requestId = UUID.randomUUID().toString();
            try (var ignored = MDC.putCloseable("requestId", requestId);
                 var reference = MDC.putCloseable("orderId", orderId.toString())) {
                service.expire(orderId, requestId, new RequestDeadline(Duration.ofSeconds(10)));
            } catch (RuntimeException deferred) {
                log.record("expiry", "deferred");
            }
            expiryCursor = orderId;
            if (System.nanoTime() - started >= Duration.ofSeconds(15).toNanos()) return;
        }
        if (batch.size() < 100) expiryCursor = START;
    }
}
