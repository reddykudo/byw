package in.byw.payment.lifecycle;

import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox & razorpay-test")
class RecoveryWorker {
    private final RecoveryService recovery;

    RecoveryWorker(RecoveryService recovery) {
        this.recovery = recovery;
    }

    @Scheduled(initialDelayString="${PAYMENT_WORKER_START_DELAY:0s}", fixedDelayString="${PAYMENT_DISCOVERY_INTERVAL:5s}")
    public void poll() {
        try {
            recovery.reconcile();
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(RecoveryWorker.class).atWarn()
                    .addKeyValue("failureType", failure.getClass().getSimpleName()).log("payment_discovery_deferred");
        }
    }
}
