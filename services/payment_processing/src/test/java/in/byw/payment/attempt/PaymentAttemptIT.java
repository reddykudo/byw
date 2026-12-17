package in.byw.payment.attempt;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import in.byw.payment.provider.PaymentProvider.GatewayCharges;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(25)
class PaymentAttemptIT {
    private final UUID aggregateId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final String providerOrderId = "order_" + orderId.toString().replace("-", "");
    private final Instant now = Instant.parse("2026-12-15T09:00:00Z");
    private final PaymentAttemptService service = new PaymentAttemptService(new AttemptRepository(),
            new CaptureRepository(JsonMapper.builder().build()), Clock.fixed(now, ZoneOffset.UTC));

    private Connection connect() throws SQLException {
        assertEquals("disposable-ci", System.getenv("PAYMENT_TEST_CLUSTER"));
        return DriverManager.getConnection(System.getenv("PAYMENT_TEST_JDBC_URL"),
                "payment_runtime", System.getenv("PAYMENT_TEST_PASSWORD"));
    }

    @BeforeEach
    void insertExpiredOrder() throws SQLException {
        String sql = """
                INSERT INTO payment_orders (id, order_id, contributor_id, payment_account_id, provider, provider_order_id, status,
                    amount_in_paise, appreciation_amount_in_paise, commission_amount_in_paise,
                    contributor_entitlement_in_paise, estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise,
                    created_at, expires_at, payment_revision)
                VALUES (?, ?, gen_random_uuid(), gen_random_uuid(), 'RAZORPAY', ?, 'CREATED', 10242, 10000, 1000, 9000, 205, 37,
                        '2026-12-15 08:00:00+00', '2026-12-15 08:30:00+00', 2)
                """;
        try (var connection = connect(); var insert = connection.prepareStatement(sql)) {
            insert.setObject(1, aggregateId);
            insert.setObject(2, orderId);
            insert.setString(3, providerOrderId);
            insert.executeUpdate();
        }
    }

    private PaymentEvidence capture(String suffix) {
        return new PaymentEvidence("pay_" + suffix, providerOrderId, 10242, "INR", PaymentStatus.CAPTURED, now);
    }

    private void process(PaymentEvidence payment) throws SQLException {
        try (var connection = connect()) {
            connection.setAutoCommit(false);
            try {
                service.apply(connection, aggregateId, payment, "fixture");
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        }
    }

    @Test
    void competingCapturesAndRepeatedEvidenceCreditExactlyOneAttempt() throws Exception {
        var first = capture("first");
        var second = capture("second");
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                process(first);
                return true;
            });
            var right = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                process(second);
                return true;
            });
            assertTrue(left.get(10, TimeUnit.SECONDS));
            assertTrue(right.get(10, TimeUnit.SECONDS));
        }
        process(first);
        process(second);
        assertEquals(2, count("payment_attempts", "payment_order_id = ?", aggregateId));
        assertEquals(1, count("payment_attempts", "payment_order_id = ? AND is_accepted", aggregateId));
        assertEquals(1, count("payment_orders", "id = ? AND status = 'PAID' AND payment_revision = 4", aggregateId));
        assertEquals(1, count("financial_transactions", "order_id = ? AND transaction_type = 'PAYMENT_CAPTURE'", orderId));
        assertEquals(1, count("financial_transactions", "order_id = ? AND transaction_type = 'UNEXPECTED_CAPTURE'", orderId));
        assertEquals(1, count("outbox_events", "order_id = ? AND event_type = 'PAYMENT_SUCCESSFUL'", orderId));
        assertEquals(1, count("payment_events", "payment_order_id = ? AND event_type = 'PAYMENT_ACCEPTED'", aggregateId));
        String sql = """
                SELECT transaction_type, count(*) AS entries,
                       sum(amount_in_minor_units) FILTER (WHERE entry_type = 'CONTRIBUTOR_ENTITLEMENT') AS entitlement
                FROM financial_transactions t JOIN financial_entries e ON e.financial_transaction_id = t.id
                WHERE t.order_id = ? GROUP BY transaction_type ORDER BY transaction_type
                """;
        try (var connection = connect(); var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(5, rows.getInt("entries"));
                assertEquals(9000, rows.getLong("entitlement"));
                assertTrue(rows.next());
                assertEquals(1, rows.getInt("entries"));
                assertNull(rows.getObject("entitlement"));
            }
        }
    }

    @Test
    void outboxConflictRollsBackAttemptHistoryLedgerAndParent() throws SQLException {
        String sql = """
                INSERT INTO outbox_events (id, order_id, event_type, event_key, payload)
                VALUES (gen_random_uuid(), ?, 'PAYMENT_SUCCESSFUL', ?, '{}'::jsonb)
                """;
        try (var connection = connect(); var insert = connection.prepareStatement(sql)) {
            insert.setObject(1, orderId);
            insert.setString(2, "PAYMENT_SUCCESSFUL:" + orderId);
            insert.executeUpdate();
        }
        var failure = assertThrows(SQLException.class, () -> process(capture("rollback")));
        assertEquals("23505", failure.getSQLState());
        assertTrue(failure.getMessage().contains("uq_outbox_events_event_key"));
        assertEquals(1, count("payment_orders", "id = ? AND status = 'CREATED' AND payment_revision = 2", aggregateId));
        assertEquals(0, count("payment_attempts", "payment_order_id = ?", aggregateId));
        assertEquals(0, count("payment_events", "payment_order_id = ?", aggregateId));
        assertEquals(0, count("financial_transactions", "order_id = ?", orderId));
    }

    private PaymentEvidence chargedCapture(Long fee, Long tax) {
        return new PaymentEvidence("pay_" + orderId.toString().replace("-", ""), providerOrderId, 10242, "INR",
                PaymentStatus.CAPTURED, now, null, new GatewayCharges(fee, tax));
    }

    @Test
    void correctionsOnlyAppendChangedChargesWithoutRepeatingThePayment() throws SQLException {
        process(chargedCapture(200L, 36L));
        process(chargedCapture(150L, null));
        process(chargedCapture(150L, null));
        process(chargedCapture(200L, 36L));
        process(chargedCapture(0L, 0L));

        assertEquals(3, count("financial_transactions",
                "order_id = ? AND transaction_type = 'GATEWAY_FEE_ADJUSTMENT'", orderId));
        assertEquals(1, count("outbox_events", "order_id = ?", orderId));
        assertEquals(1, count("payment_orders", "id = ? AND payment_revision = 3", aggregateId));
        assertComponent("ACTUAL_GATEWAY_FEE", 4, 0);
        assertComponent("ACTUAL_GATEWAY_TAX", 2, 0);
        assertComponent("CONTRIBUTOR_ENTITLEMENT", 1, 9000);
    }

    @Test
    void firstVerifiedZeroAfterUnknownChargesIsRecordedOnce() throws SQLException {
        process(capture(orderId.toString().replace("-", "")));
        assertComponent("ACTUAL_GATEWAY_FEE", 0, 0);
        process(chargedCapture(0L, 0L));
        process(chargedCapture(0L, 0L));
        assertComponent("ACTUAL_GATEWAY_FEE", 1, 0);
        assertComponent("ACTUAL_GATEWAY_TAX", 1, 0);
    }

    private void assertComponent(String type, int entries, long total) throws SQLException {
        String sql = """
                SELECT count(*), coalesce(sum(e.amount_in_minor_units), 0)
                FROM financial_transactions t JOIN financial_entries e ON e.financial_transaction_id = t.id
                WHERE t.order_id = ? AND e.entry_type = ?
                """;
        try (var connection = connect(); var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            statement.setString(2, type);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(entries, rows.getInt(1));
                assertEquals(total, rows.getLong(2));
            }
        }
    }

    @Test
    void committedCaptureCannotAcquireNewEntries() throws SQLException {
        process(capture("sealed"));
        String sql = """
                INSERT INTO financial_entries (id, financial_transaction_id, entry_type, amount_in_minor_units, currency)
                SELECT gen_random_uuid(), id, 'ACTUAL_GATEWAY_FEE', 5, 'INR'
                FROM financial_transactions WHERE order_id = ?
                """;
        try (var connection = connect(); var insert = connection.prepareStatement(sql)) {
            insert.setObject(1, orderId);
            assertEquals("23514", assertThrows(SQLException.class, insert::executeUpdate).getSQLState());
        }
    }

    @Test
    void adjustmentCannotCreditEarningsOrRemainEmpty() throws SQLException {
        process(capture("invalidAdjustment"));
        String sql = """
                INSERT INTO financial_transactions (id, payment_attempt_id, order_id, transaction_key,
                    transaction_type, transaction_source, related_transaction_id)
                SELECT ?, payment_attempt_id, order_id, ?, 'GATEWAY_FEE_ADJUSTMENT', 'PROVIDER_API', id
                FROM financial_transactions WHERE order_id = ? AND transaction_type = 'PAYMENT_CAPTURE'
                """;
        for (boolean includeEarnings : new boolean[]{false, true}) {
            UUID adjustmentId = UUID.randomUUID();
            try (var connection = connect(); var insert = connection.prepareStatement(sql)) {
                connection.setAutoCommit(false);
                insert.setObject(1, adjustmentId);
                insert.setString(2, adjustmentId.toString());
                insert.setObject(3, orderId);
                assertEquals(1, insert.executeUpdate());
                if (includeEarnings) {
                    try (var entry = connection.prepareStatement("""
                            INSERT INTO financial_entries (id, financial_transaction_id, entry_type,
                                amount_in_minor_units, currency)
                            VALUES (gen_random_uuid(), ?, 'CONTRIBUTOR_ENTITLEMENT', 1, 'INR')
                            """)) {
                        entry.setObject(1, adjustmentId);
                        entry.executeUpdate();
                    }
                }
                assertEquals("23514", assertThrows(SQLException.class, connection::commit).getSQLState());
            }
        }
        assertEquals(1, count("financial_transactions", "order_id = ?", orderId));
    }

    private int count(String table, String condition, UUID id) throws SQLException {
        String sql = "SELECT count(*) FROM " + table + " WHERE " + condition;
        try (var connection = connect(); var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, id);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }
}
