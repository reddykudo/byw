package in.byw.order.history.adapter.persistence;

import in.byw.order.history.application.HistoryService;
import in.byw.order.privacy.FieldEncryption;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoryRepositoryIT {
    private final String url = System.getenv("ORDER_TEST_JDBC_URL");
    private final String password = System.getenv("ORDER_TEST_PASSWORD");
    private final UUID owner = UUID.randomUUID();
    private final FieldEncryption encryption = new FieldEncryption(1, Map.of(1, new byte[32]));
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    private HistoryRepository reader;
    private HistoryService service;

    @BeforeEach
    void connect() throws Exception {
        assertEquals("disposable-ci", System.getenv("ORDER_TEST_CLUSTER"));
        DataSource source = mock(DataSource.class);
        when(source.getConnection()).thenAnswer(call -> DriverManager.getConnection(url, "order_runtime", password));
        reader = new HistoryRepository(source, metrics);
        service = new HistoryService(reader, encryption::decrypt, step -> {});
    }

    private void insert(UUID id, boolean successful, boolean consent, byte[] encryptedName) throws Exception {
        String sql = """
                INSERT INTO orders(id, contributor_id, payment_account_id, appreciation_item_id, item_name_snapshot,
                    item_price_in_paise, commission_config_id, commission_rate_bps, commission_amount_in_paise,
                    contributor_entitlement_in_paise, estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise,
                    total_payable_in_paise, created_at, expires_at, status, successful_payment_id, completed_at)
                SELECT ?, ?, gen_random_uuid(), item.id, 'Historical Tea', 10000, config.id, 1000, 1000, 9000, 205, 37,
                       10242, '2026-12-15 10:00:00+00', '2026-12-15 10:30:00+00', ?, ?,
                       CASE WHEN ? THEN TIMESTAMPTZ '2026-12-15 10:01:00.123456+00' END
                FROM appreciation_items item CROSS JOIN commission_configs config
                WHERE item.name = 'Tea' AND config.is_active
                """;
        String adminPassword = System.getenv().getOrDefault("ORDER_MIGRATION_PASSWORD", password);
        try (var connection = DriverManager.getConnection(url, "order_migration", adminPassword);
             var order = connection.prepareStatement(sql);
             var details = connection.prepareStatement("""
                     INSERT INTO order_appreciator_details(id, order_id, name_encrypted, sharing_consent, consent_version)
                     VALUES (gen_random_uuid(), ?, ?, ?, 'v1')
                     """)) {
            order.setObject(1, id);
            order.setObject(2, owner);
            order.setString(3, successful ? "SUCCESSFUL" : "CREATED");
            order.setObject(4, successful ? UUID.randomUUID() : null);
            order.setBoolean(5, successful);
            assertEquals(1, order.executeUpdate());
            details.setObject(1, id);
            details.setBytes(2, encryptedName);
            details.setBoolean(3, consent);
            details.executeUpdate();
        }
    }

    @Test
    void scopesReadsUsesPostgresTieOrderAndMasksBeforeReturningFromSql() throws Exception {
        UUID high = new UUID(owner.getMostSignificantBits() | Long.MIN_VALUE, owner.getLeastSignificantBits());
        UUID low = new UUID(owner.getMostSignificantBits() & Long.MAX_VALUE, owner.getLeastSignificantBits());
        UUID pending = UUID.randomUUID();
        insert(high, true, false, new byte[]{1});
        insert(low, true, true, encryption.encrypt(low, "name", "Shared fixture"));
        insert(pending, false, true, new byte[]{2});
        assertNull(reader.detail(owner, high).orElseThrow().name());
        assertTrue(reader.detail(UUID.randomUUID(), low).isEmpty());
        assertTrue(reader.detail(owner, pending).isEmpty());
        assertTrue(reader.list(UUID.randomUUID(), null, 21).isEmpty());
        var first = service.list(owner, 1, null, () -> Duration.ofSeconds(5));
        assertEquals(high, first.transactions().getFirst().orderId());
        assertTrue(first.transactions().getFirst().appreciator().anonymous());
        var second = service.list(owner, 1, first.next(), () -> Duration.ofSeconds(5));
        assertNull(second.next());
        var detail = service.detail(owner, low, () -> Duration.ofSeconds(5));
        assertEquals(detail, second.transactions().getFirst());
        assertEquals("Shared fixture", detail.appreciator().name());
        assertEquals("Historical Tea", detail.appreciation().name());
        assertEquals(3, metrics.get("order.history.db").tag("operation", "list").timer().count());
    }

    @Test
    void corruptSharedCiphertextFailsTheWholePage() throws Exception {
        insert(UUID.randomUUID(), true, true, new byte[]{1});
        assertThrows(IllegalStateException.class, () -> service.list(owner, 20, null, () -> Duration.ofSeconds(5)));
    }
}
