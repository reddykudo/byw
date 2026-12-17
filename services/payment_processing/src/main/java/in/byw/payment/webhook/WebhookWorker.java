package in.byw.payment.webhook;

import java.sql.SQLException;
import java.time.Duration;
import in.byw.payment.api.RequestDeadline;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@Profile("sandbox & razorpay-test")
class WebhookWorker {
    private static final Logger LOG = LoggerFactory.getLogger(WebhookWorker.class);
    private final WebhookJobs jobs;
    private final PaymentProvider provider;
    private final WebhookEvidenceHandler handler;

    WebhookWorker(WebhookJobs jobs, PaymentProvider provider, ObjectProvider<WebhookEvidenceHandler> handlers) {
        this.jobs = jobs;
        this.provider = provider;
        this.handler = handlers.getIfAvailable();
        if (handler == null) {
            LOG.warn("Webhook processing paused until payment evidence handling is available");
        }
    }

    @Scheduled(fixedDelayString = "${WEBHOOK_SCHEDULER_INTERVAL:5s}")
    void poll() {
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
            LOG.error("Webhook processing interrupted; pending leases will be checked");
        }
    }

    private void process(WebhookJobs.Claim claim) throws SQLException {
        try (var ignored = MDC.putCloseable("requestId", claim.requestId())) {
            var deadline = new RequestDeadline(Duration.ofSeconds(25));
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
                var completion = jobs.complete(claim, order, payment, handler);
                if (completion == WebhookJobs.Completion.REFETCH) {
                    jobs.retry(claim, WebhookJobs.Failure.STALE_OBSERVATION);
                } else if (completion == WebhookJobs.Completion.UNKNOWN_ASSOCIATION) {
                    jobs.retry(claim, WebhookJobs.Failure.UNKNOWN_ASSOCIATION);
                }
            } catch (WebhookEvidenceHandler.MissingEventTime missing) {
                jobs.retry(claim, WebhookJobs.Failure.MISSING_EVENT_TIME);
            } catch (WebhookEvidenceHandler.EvidenceConflict conflict) {
                LOG.error("Conflicting payment evidence requires investigation");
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
