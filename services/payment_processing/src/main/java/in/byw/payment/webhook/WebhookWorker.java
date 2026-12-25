package in.byw.payment.webhook;

import in.byw.payment.attempt.PaymentEvidenceWriter;

import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;

import in.byw.payment.attempt.EvidenceFailure.EvidenceConflict;

import java.sql.SQLException;
import java.time.Duration;
import in.byw.payment.application.Deadline;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@Profile("sandbox & razorpay-test")
public class WebhookWorker {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookWorker.class);
    private final WebhookJobs jobs;
    private final PaymentProvider provider;
    private final PaymentEvidenceWriter handler;
    private final int clockSkewSeconds;

    WebhookWorker(WebhookJobs jobs, PaymentProvider provider, ObjectProvider<PaymentEvidenceWriter> handlers,
                  @Value("${PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS:2}") int clockSkewSeconds) {
        if (clockSkewSeconds < 0 || clockSkewSeconds > 30) {
            throw new IllegalArgumentException("PAYMENT_WEBHOOK_CLOCK_SKEW_SECONDS must be between 0 and 30");
        }
        this.clockSkewSeconds = clockSkewSeconds;
        LOG.atInfo().addKeyValue("clockSkewSeconds", clockSkewSeconds).log("webhook_timing_configured");
        this.jobs = jobs;
        this.provider = provider;
        this.handler = handlers.getIfAvailable();
        if (handler == null) {
            LOG.atWarn().addKeyValue("operation", "WebhookWorker").log("Webhook processing paused until payment evidence handling is available");
        }
    }

    @Scheduled(initialDelayString="${PAYMENT_WORKER_START_DELAY:0s}", fixedDelayString = "${WEBHOOK_SCHEDULER_INTERVAL:5s}")
    public void poll() {
        if (handler == null) {
            return;
        }
        try {
            jobs.recoverExpired();
            var claim = jobs.claim();
            if (claim.isPresent()) {
                process(claim.get());
            }
        } catch (SQLException | RuntimeException failure) {
            // Commit outcome may be unknown. Recovery can reclaim only an expired PROCESSING row.
            LOG.atError().addKeyValue("operation", "WebhookWorker").log("Webhook processing interrupted; pending leases will be checked");
        }
    }

    private void process(WebhookJobs.Claim claim) throws SQLException {
        try (var ignored = MDC.putCloseable("requestId", claim.requestId())) {
            var deadline = Deadline.after(Duration.ofSeconds(25));
            PaymentProvider.PaymentEvidence payment;
            PaymentProvider.ProviderOrder order;
            try {
                payment = provider.fetchPayment(claim.providerPaymentId(), deadline);
                order = provider.fetchOrder(claim.providerOrderId(), deadline);
            } catch (PaymentProvider.EvidenceUnavailable unavailable) {
                jobs.retry(claim, WebhookJobs.Failure.PROVIDER_UNAVAILABLE);
                return;
            }
            if (!claim.providerPaymentId().equals(payment.providerPaymentId())
                    || !claim.providerOrderId().equals(payment.providerOrderId())
                    || !claim.providerOrderId().equals(order.providerOrderId())
                    || !confirmed(claim.eventType(), payment.status())) {
                jobs.retry(claim, WebhookJobs.Failure.INCONSISTENT_EVIDENCE);
                return;
            }
            try {
                var evidence = claim.timing().confirm(claim.eventType(), payment, clockSkewSeconds);
                LOG.atDebug().addKeyValue("eventType", claim.eventType())
                        .addKeyValue("eventSeconds", claim.timing().eventSeconds())
                        .addKeyValue("receivedAt", claim.timing().receivedAt())
                        .addKeyValue("clockSkewSeconds", clockSkewSeconds)
                        .addKeyValue("timeSource", evidence.timeSource()).log("payment_timing_checked");
                var completion = jobs.complete(claim, order, evidence, handler);
                if (completion == WebhookJobs.Completion.REFETCH) {
                    jobs.retry(claim, WebhookJobs.Failure.STALE_OBSERVATION);
                } else if (completion == WebhookJobs.Completion.UNKNOWN_ASSOCIATION) {
                    jobs.retry(claim, WebhookJobs.Failure.UNKNOWN_ASSOCIATION);
                }
            } catch (MissingEventTime missing) {
                jobs.retry(claim, WebhookJobs.Failure.MISSING_EVENT_TIME);
            } catch (EvidenceConflict conflict) {
                LOG.atError().addKeyValue("operation", "WebhookWorker").log("Conflicting payment evidence requires investigation");
                jobs.retry(claim, WebhookJobs.Failure.INCONSISTENT_EVIDENCE);
            }
        }
    }

    private boolean confirmed(String event, PaymentStatus status) {
        // A newer verified capture can supersede an earlier failure or authorization.
        return switch (event) {
            case "order.paid", "payment.captured" -> status == PaymentStatus.CAPTURED;
            case "payment.failed", "payment.authorized" -> status != PaymentStatus.PENDING;
            default -> false;
        };
    }
}
