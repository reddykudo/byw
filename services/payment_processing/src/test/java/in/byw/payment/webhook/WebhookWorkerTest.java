package in.byw.payment.webhook;

import in.byw.payment.attempt.PaymentEvidenceWriter;

import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebhookWorkerTest {
    private final WebhookJobs jobs = mock(WebhookJobs.class);
    private final PaymentProvider provider = mock(PaymentProvider.class);
    private final PaymentEvidenceWriter handler = mock(PaymentEvidenceWriter.class);
    private final WebhookTiming untimed = new WebhookTiming("captured", 10242, "INR", null, java.time.Instant.EPOCH);
    private final WebhookJobs.Claim claim = new WebhookJobs.Claim(UUID.randomUUID(), 3, 2,
            "fixture", "order_fixture", "pay_fixture", "payment.captured", -1, untimed);
    private final PaymentProvider.ProviderOrder order = new PaymentProvider.ProviderOrder(
            "order_fixture", UUID.randomUUID(), 10242, "INR");
    private final PaymentProvider.PaymentEvidence capture = new PaymentProvider.PaymentEvidence(
            "pay_fixture", "order_fixture", 10242, "INR", PaymentStatus.CAPTURED, null);

    @SuppressWarnings("unchecked")
    private WebhookWorker worker(PaymentEvidenceWriter consumer) {
        ObjectProvider<PaymentEvidenceWriter> handlers = mock(ObjectProvider.class);
        when(handlers.getIfAvailable()).thenReturn(consumer);
        return new WebhookWorker(jobs, provider, handlers, 2);
    }

    @Test
    void rejectsUnsafeClockSkewAtStartup() {
        for (int seconds : new int[]{-1, 31}) {
            assertThrows(IllegalArgumentException.class, () -> new WebhookWorker(jobs, provider, null, seconds));
        }
    }

    @Test
    void doesNotConsumeEventsWithoutAHandler() {
        worker(null).poll();
        verifyNoInteractions(jobs, provider);
    }

    @Test
    void emptyQueueSkipsProvider() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.empty());
        worker(handler).poll();
        verify(jobs).recoverExpired();
        verifyNoInteractions(provider);
    }

    @Test
    void fetchesOutsideClaimAndBeforeFinalization() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(capture);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        worker(handler).poll();
        var sequence = inOrder(jobs, provider);
        sequence.verify(jobs).recoverExpired();
        sequence.verify(jobs).claim();
        sequence.verify(provider).fetchPayment(eq("pay_fixture"), any());
        sequence.verify(provider).fetchOrder(eq("order_fixture"), any());
        sequence.verify(jobs).complete(claim, order, capture, handler);
        assertNull(MDC.get("requestId"));
    }

    @Test
    void unavailableEvidenceReschedulesOnlyTheClaim() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenThrow(new PaymentProvider.EvidenceUnavailable());
        worker(handler).poll();
        verify(jobs).retry(claim, WebhookJobs.Failure.PROVIDER_UNAVAILABLE);
        verify(jobs, never()).complete(any(), any(), any(), any());
        verify(provider, never()).createOrder(any(), any());
        assertNull(MDC.get("requestId"));
    }

    @Test
    void captureNotificationCannotOverrideAuthorizedOnlyEvidence() throws SQLException {
        var authorized = new PaymentProvider.PaymentEvidence("pay_fixture", "order_fixture",
                10242, "INR", PaymentStatus.AUTHORIZED, null);
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(authorized);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        worker(handler).poll();
        verify(jobs).retry(claim, WebhookJobs.Failure.INCONSISTENT_EVIDENCE);
        verify(jobs, never()).complete(any(), any(), any(), any());
    }

    @Test
    void passesUnexpectedCaptureForAccountingEvenWhenAmountDiffers() throws SQLException {
        var unexpected = new PaymentProvider.PaymentEvidence("pay_fixture", "order_fixture",
                500, "USD", PaymentStatus.CAPTURED, null);
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(unexpected);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        when(jobs.complete(claim, order, unexpected, handler)).thenReturn(WebhookJobs.Completion.STALE);
        worker(handler).poll();
        verify(jobs).complete(claim, order, unexpected, handler);
        verify(jobs, never()).retry(any(), any());
    }

    @Test
    void unknownLocalAssociationStaysRecoverable() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(capture);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        when(jobs.complete(claim, order, capture, handler)).thenReturn(WebhookJobs.Completion.UNKNOWN_ASSOCIATION);
        worker(handler).poll();
        verify(jobs).retry(claim, WebhookJobs.Failure.UNKNOWN_ASSOCIATION);
    }

    @Test
    void failedNotificationAllowsNewerVerifiedAuthorization() throws SQLException {
        var earlier = new WebhookJobs.Claim(claim.id(), 3, 2, "fixture", "order_fixture", "pay_fixture", "payment.failed", -1, untimed);
        var authorization = new PaymentProvider.PaymentEvidence("pay_fixture", "order_fixture", 10242, "INR",
                PaymentStatus.AUTHORIZED, null);
        when(jobs.claim()).thenReturn(Optional.of(earlier));
        when(provider.fetchPayment(anyString(), any())).thenReturn(authorization);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        worker(handler).poll();
        verify(jobs).complete(earlier, order, authorization, handler);
        verify(jobs, never()).retry(any(), any());
    }

    @Test
    void reschedulesIncompleteEvidenceAfterRollback() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(capture);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        when(jobs.complete(claim, order, capture, handler)).thenThrow(new MissingEventTime());
        worker(handler).poll();
        verify(jobs).retry(claim, WebhookJobs.Failure.MISSING_EVENT_TIME);
        assertNull(MDC.get("requestId"));
    }

    @Test
    void retryDelaysStayWithinExponentialBounds() {
        for (int attempt = 1; attempt <= 6; attempt++) {
            Duration delay = WebhookJobs.retryDelay(attempt);
            assertTrue(delay.compareTo(Duration.ofSeconds(30)) >= 0);
            assertTrue(delay.compareTo(Duration.ofSeconds(Math.min(900, 30L << (attempt - 1)))) <= 0);
        }
    }

    @Test
    void competingFeeChangeRequiresFreshEvidence() throws SQLException {
        when(jobs.claim()).thenReturn(Optional.of(claim));
        when(provider.fetchPayment(anyString(), any())).thenReturn(capture);
        when(provider.fetchOrder(anyString(), any())).thenReturn(order);
        when(jobs.complete(claim, order, capture, handler)).thenReturn(WebhookJobs.Completion.REFETCH);
        worker(handler).poll();
        verify(jobs).retry(claim, WebhookJobs.Failure.STALE_OBSERVATION);
    }
}
