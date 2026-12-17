package in.byw.payment.monitoring;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox & razorpay-test")
public class QueueMetrics {
    private final QueueRepository repository;
    private volatile QueueRepository.Snapshot snapshot;

    QueueMetrics(QueueRepository repository, MeterRegistry registry) {
        this.repository = repository;
        register(registry, "webhook", QueueRepository.Snapshot::webhook);
        register(registry, "event_time", QueueRepository.Snapshot::timing);
        register(registry, "outbox", QueueRepository.Snapshot::outbox);
    }

    private void register(MeterRegistry registry, String queue,
                          Function<QueueRepository.Snapshot, QueueRepository.Queue> select) {
        Gauge.builder("payment.queue.backlog", this, metrics -> metrics.value(select, QueueRepository.Queue::backlog))
                .tag("queue", queue).register(registry);
        Gauge.builder("payment.queue.oldest.seconds", this, metrics -> metrics.value(select, QueueRepository.Queue::oldestSeconds))
                .tag("queue", queue).register(registry);
        Gauge.builder("payment.queue.failed", this, metrics -> metrics.value(select, QueueRepository.Queue::failed))
                .tag("queue", queue).register(registry);
    }

    private double value(Function<QueueRepository.Snapshot, QueueRepository.Queue> select,
                         ToDoubleFunction<QueueRepository.Queue> measure) {
        var current = snapshot;
        return current == null ? Double.NaN : measure.applyAsDouble(select.apply(current));
    }

    @Scheduled(initialDelayString="${PAYMENT_WORKER_START_DELAY:0s}", fixedDelayString="30s")
    public void refresh() {
        try {
            snapshot = repository.read();
        } catch (SQLException | RuntimeException failure) {
            snapshot = null;
            LoggerFactory.getLogger(QueueMetrics.class).atWarn()
                    .addKeyValue("failureType", failure.getClass().getSimpleName()).log("payment_queue_read_failed");
        }
    }
}
