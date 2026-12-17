package in.byw.payment.attempt;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import in.byw.payment.attempt.AttemptTransition.Aggregate;
import in.byw.payment.attempt.AttemptTransition.Attempt;
import in.byw.payment.provider.PaymentProvider.GatewayCharges;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentAttemptServiceTest {
    private final Instant now = Instant.parse("2026-12-15T09:00:00Z");
    private final Connection connection = mock(Connection.class);
    private final AttemptRepository attempts = mock(AttemptRepository.class);
    private final CaptureRepository captures = mock(CaptureRepository.class);
    private final PaymentAttemptService service = new PaymentAttemptService(attempts, captures,
            Clock.fixed(now, ZoneOffset.UTC));
    private final Aggregate parent = new Aggregate(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "order_example", false, 10242, 10000, 1000, 9000, 205, 37,
            now.minusSeconds(3600), now.minusSeconds(1800), 4);
    private final UUID attemptId = UUID.randomUUID();
    private final PaymentEvidence payment = new PaymentEvidence("pay_example", "order_example",
            10242, "INR", PaymentStatus.CAPTURED, now.minusSeconds(1));

    @BeforeEach
    void setup() throws SQLException {
        when(attempts.lockAggregate(connection, parent.id())).thenReturn(parent);
        when(attempts.save(eq(connection), eq(parent), any(), any(), anyBoolean(), eq(now))).thenReturn(attemptId);
        when(attempts.advance(eq(connection), eq(parent), anyBoolean(), eq(now))).thenReturn(5L);
    }

    @Test
    void refusesAutoCommitBeforeWritingAnything() throws SQLException {
        when(connection.getAutoCommit()).thenReturn(true);
        assertThrows(IllegalStateException.class, () -> service.apply(connection, parent.id(), payment, "request"));
        verifyNoInteractions(attempts, captures);
    }

    @Test
    void acceptsVerifiedLateRecoveryInTheCallersTransaction() throws SQLException {
        Attempt failed = new Attempt(attemptId, parent.id(), PaymentStatus.FAILED, 10242, "INR", null, 1);
        when(attempts.findAttempt(connection, "pay_example")).thenReturn(failed);
        service.apply(connection, parent.id(), payment, "request");
        var sequence = inOrder(attempts, captures);
        sequence.verify(attempts).lockAggregate(connection, parent.id());
        sequence.verify(attempts).save(connection, parent, failed, payment, true, now);
        sequence.verify(attempts).advance(connection, parent, true, now);
        sequence.verify(attempts).history(connection, "WEBHOOK", parent.id(), attemptId, "PAYMENT_LATE_RECOVERY",
                null, null, "request", payment.capturedAt(), 5);
        sequence.verify(captures).ledger(connection, parent, attemptId, payment, true, "WEBHOOK");
        sequence.verify(attempts).history(connection, "WEBHOOK", parent.id(), null, "PROVIDER_ORDER_PAID",
                "CREATED", "PAID", "request", payment.capturedAt(), 5);
        sequence.verify(captures).enqueueSuccess(connection, parent, attemptId, payment.capturedAt(), 5, now);
        verify(connection, never()).commit();
        verify(connection, never()).close();
    }

    @Test
    void rejectsIncompleteCaptureWithoutAdvancingRevision() throws SQLException {
        var missing = new PaymentEvidence("pay_example", "order_example", 10242, "INR", PaymentStatus.CAPTURED, null);
        assertThrows(MissingEventTime.class, () -> service.apply(connection, parent.id(), missing, "request"));
        verify(attempts, never()).advance(any(), any(), anyBoolean(), any());
        verifyNoInteractions(captures);
    }

    @Test
    void wrongAmountHasOnlyUnexpectedLedgerAndNoEntitlementEvent() throws SQLException {
        var wrong = new PaymentEvidence("pay_example", "order_example", 500, "INR", PaymentStatus.CAPTURED, null);
        service.apply(connection, parent.id(), wrong, "request");
        verify(attempts).advance(connection, parent, false, now);
        verify(captures).ledger(connection, parent, attemptId, wrong, false, "WEBHOOK");
        verifyNoMoreInteractions(captures);
    }

    @Test
    void duplicateCaptureDoesNotAdvanceOrRepeatEffects() throws SQLException {
        when(attempts.findAttempt(connection, "pay_example")).thenReturn(
                new Attempt(attemptId, parent.id(), PaymentStatus.CAPTURED, 10242, "INR", payment.capturedAt(), 1));
        service.apply(connection, parent.id(), payment, "request");
        verify(attempts, never()).advance(any(), any(), anyBoolean(), any());
        verifyNoInteractions(captures);
    }

    @Test
    void propagatesOutboxFailureToWebhookTransactionOwner() throws SQLException {
        doThrow(new SQLException()).when(captures).enqueueSuccess(connection, parent, attemptId, payment.capturedAt(), 5, now);
        assertThrows(SQLException.class, () -> service.apply(connection, parent.id(), payment, "request"));
        verify(connection, never()).commit();
    }

    @Test
    void failureIsAnEventWithoutFinancialEffects() throws SQLException {
        var failed = new PaymentEvidence("pay_example", "order_example", 10242, "INR", PaymentStatus.FAILED, null, now);
        service.apply(connection, parent.id(), failed, "request");
        verify(captures).enqueueFailure(connection, parent, attemptId, now, 5, now);
        verifyNoMoreInteractions(captures);
    }

    @Test
    void repeatedCaptureWithNewChargesOnlyReconcilesLedger() throws SQLException {
        var previous = new Attempt(attemptId, parent.id(), PaymentStatus.CAPTURED, 10242, "INR", payment.capturedAt(), 1);
        when(attempts.findAttempt(connection, "pay_example")).thenReturn(previous);
        var updated = new PaymentEvidence("pay_example", "order_example", 10242, "INR",
                PaymentStatus.CAPTURED, payment.capturedAt(), null, new GatewayCharges(210L, 38L));
        service.apply(connection, parent.id(), updated, "request");
        verify(captures).adjustCharges(connection, parent, previous, updated, now);
        verifyNoMoreInteractions(captures);
        verify(attempts, never()).advance(any(), any(), anyBoolean(), any());
    }
}
