package in.byw.payment.webhook;

import in.byw.payment.attempt.PaymentEvidenceWriter;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.provider.PaymentProvider.ProviderOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Timeout(20)
class WebhookJobsIT {
    private final DataSource database = mock(DataSource.class);
    private final Clock clock = mock(Clock.class);
    private final WebhookJobs jobs = new WebhookJobs(database, clock);
    private final Instant start = Instant.parse("2100-01-01T00:00:00Z");
    private final UUID aggregateId = UUID.randomUUID();
    private final ProviderOrder order = new ProviderOrder("order_worker", UUID.randomUUID(), 100, "INR");
    private final PaymentEvidence payment = new PaymentEvidence("pay_worker", order.providerOrderId(),
            100, "INR", PaymentStatus.AUTHORIZED, null);

    @BeforeEach
    void prepareIsolatedQueue() throws Exception {
        assertEquals("disposable-ci", System.getenv("PAYMENT_TEST_CLUSTER"));
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(
                System.getenv("PAYMENT_TEST_JDBC_URL"), "payment_runtime", System.getenv("PAYMENT_TEST_PASSWORD")));
        when(clock.instant()).thenReturn(start);
        var inbox = new WebhookInbox(database, JsonMapper.builder().build());
        var event = new WebhookInbox.Event("payment.authorized", order.providerOrderId(), payment.providerPaymentId(),
                100, "INR", "authorized");
        inbox.receive(UUID.randomUUID().toString(), event, "worker-test");
    }

    @Test
    void oneWinnerStaleCompletionAndExpiredHandlerRollback() throws Exception {
        insertOrder();
        var barrier = new CyclicBarrier(2);
        WebhookJobs.Claim original;
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return jobs.claim();
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return jobs.claim();
            });
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            assertNotEquals(left.isPresent(), right.isPresent());
            original = left.or(() -> right).orElseThrow();
        }

        when(clock.instant()).thenReturn(start.plusSeconds(60));
        jobs.recoverExpired();
        var current = jobs.claim().orElseThrow();
        assertEquals(original.id(), current.id());
        assertTrue(current.version() > original.version());
        assertEquals(2, current.attempt());
        var rejected = mock(PaymentEvidenceWriter.class);
        jobs.retry(original, WebhookJobs.Failure.PROVIDER_UNAVAILABLE);
        assertEquals(WebhookJobs.Completion.STALE, jobs.complete(original, order, payment, rejected));
        verifyNoInteractions(rejected);

        assertEquals(WebhookJobs.Completion.STALE, jobs.complete(current, order, payment,
                (connection, id, evidence, requestId, source) -> {
                    incrementVersion(connection, id);
                    when(clock.instant()).thenReturn(start.plusSeconds(120));
                }));
        assertVersion(0);
        jobs.recoverExpired();
        var retry = jobs.claim().orElseThrow();
        assertEquals(WebhookJobs.Completion.PROCESSED, jobs.complete(retry, order, payment,
                (connection, id, evidence, requestId, source) -> incrementVersion(connection, id)));
        assertVersion(1);
        assertEquals(WebhookJobs.Completion.STALE, jobs.complete(retry, order, payment, rejected));
        assertTrue(jobs.claim().isEmpty());
    }

    @Test
    void exhaustedRetriesLeaveTerminalFailureForOperator() throws Exception {
        UUID id = null;
        for (int attempt = 1; attempt <= 6; attempt++) {
            var claim = jobs.claim().orElseThrow();
            id = claim.id();
            assertEquals(attempt, claim.attempt());
            jobs.retry(claim, WebhookJobs.Failure.PROVIDER_UNAVAILABLE);
            assertTrue(jobs.claim().isEmpty());
            when(clock.instant()).thenReturn(start.plusSeconds(901L * attempt));
        }
        assertTrue(jobs.claim().isEmpty());
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("SELECT status FROM webhook_events WHERE id = ?")) {
            statement.setObject(1, id);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("FAILED", rows.getString(1));
            }
        }
    }

    private void insertOrder() throws SQLException {
        String sql = """
                INSERT INTO payment_orders (id, order_id, contributor_id, payment_account_id, provider, provider_order_id, status,
                     amount_in_paise, appreciation_amount_in_paise, commission_amount_in_paise,
                     contributor_entitlement_in_paise, estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise,
                     expires_at)
                VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), 'RAZORPAY', ?, 'CREATED', 100, 100, 0, 100, 0, 0, now() + interval '30 minutes')
                """;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, aggregateId);
            statement.setObject(2, order.receipt());
            statement.setString(3, order.providerOrderId());
            statement.executeUpdate();
        }
    }

    private void incrementVersion(Connection connection, UUID id) throws SQLException {
        assertFalse(connection.getAutoCommit());
        assertEquals(aggregateId, id);
        try (var statement = connection.prepareStatement("UPDATE payment_orders SET version = version + 1 WHERE id = ?")) {
            statement.setObject(1, id);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private void assertVersion(long expected) throws SQLException {
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("SELECT version FROM payment_orders WHERE id = ?")) {
            statement.setObject(1, aggregateId);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(expected, rows.getLong(1));
            }
        }
    }
}
