package in.byw.order.creation.adapter.persistence;

import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderPreparation;
import in.byw.order.creation.application.OrderGateway;
import in.byw.order.creation.application.OrderStore;
import in.byw.order.creation.domain.CreateOrderRequest;
import in.byw.order.privacy.FieldEncryption;
import java.sql.DriverManager;
import java.time.Clock;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Only run in a freshly provisioned CI cluster. Every JDBC operation uses real PostgreSQL.
@Timeout(20)
class OrderCreationIT {
    private final String url = System.getenv("ORDER_TEST_JDBC_URL");
    private final String password = System.getenv("ORDER_TEST_PASSWORD");
    private final OrderPreparation preparation = new OrderPreparation(Clock.systemUTC(),
            new FieldEncryption(1, Map.of(1, new byte[32]))::encrypt);
    private OrderCreationRepository repository;
    private OrderFinalizationRepository finalization;
    private UUID itemId;

    @BeforeEach
    void connect() throws Exception {
        assertEquals("disposable-ci", System.getenv("ORDER_TEST_CLUSTER"));
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(url, "order_runtime", password));
        finalization = new OrderFinalizationRepository(database, Clock.systemUTC());
        repository = new OrderCreationRepository(database, preparation);
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("SELECT id FROM appreciation_items WHERE name = 'Tea'");
             var rows = statement.executeQuery()) {
            assertTrue(rows.next());
            itemId = rows.getObject(1, UUID.class);
        }
    }

    @Test
    void concurrentReservationsHaveOneWinner() throws Exception {
        UUID key = UUID.randomUUID();
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repository.reserve(key);
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return repository.reserve(key);
            });
            var left = first.get(10, TimeUnit.SECONDS);
            var right = second.get(10, TimeUnit.SECONDS);
            assertEquals(left.id(), right.id());
            assertNotEquals(left.duplicate(), right.duplicate());
        }
    }

    @Test
    void detailsFailureRollsBackOrderAndAuditBeforeSameReservationCanCommit() throws Exception {
        UUID key = UUID.randomUUID();
        UUID reservation = repository.reserve(key).id();
        UUID order = UUID.randomUUID();
        UUID contributor = UUID.randomUUID();
        UUID paymentAccountId = UUID.randomUUID();
        var price = new CreateOrderRequest.Pricing(10000, 205, 37, 10242, "INR");
        var request = new CreateOrderRequest("creator01", itemId, price,
                new CreateOrderRequest.Appreciator("Fixture", null, null), null);
        var invalid = new OrderPreparation.Details(null, null, null, false, true, "v1");
        var broken = new OrderStore.Creation(reservation, order, contributor, paymentAccountId,
                request, price, Optional.of(invalid), "rollback-check");
        assertThrows(CreationFailure.class, () -> repository.create(broken));
        assertNull(repository.reserve(key).orderId());
        assertCounts(order, 0);

        var valid = new OrderStore.Creation(reservation, order, contributor, paymentAccountId,
                request, price, preparation.encryptDetails(order, request), "commit-check");
        var created = repository.create(valid);
        assertEquals(paymentAccountId, created.paymentAccountId());
        try (var connection = DriverManager.getConnection(url, "order_runtime", password);
             var statement = connection.prepareStatement("SELECT payment_account_id FROM orders WHERE id=?")) {
            statement.setObject(1, order);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(paymentAccountId, rows.getObject(1, UUID.class));
            }
        }
        assertEquals(1000, created.snapshot().commissionAmountInPaise());
        assertEquals(order, repository.reserve(key).orderId());
        assertThrows(CreationFailure.class, () -> repository.create(valid));
        assertCounts(order, 1);
    }

    @Test
    void unknownPaymentBindsOnceAndWrongAssociationRollsBack() {
        UUID key = UUID.randomUUID();
        UUID reservation = repository.reserve(key).id();
        UUID order = UUID.randomUUID();
        UUID paymentOrder = UUID.randomUUID();
        var price = new CreateOrderRequest.Pricing(10000, 205, 37, 10242, "INR");
        var request = new CreateOrderRequest("creator01", itemId, price, null, null);
        repository.create(new OrderStore.Creation(reservation, order, UUID.randomUUID(), UUID.randomUUID(),
                request, price, Optional.empty(), "create-check"));

        var unknown = new OrderGateway.Payment(paymentOrder, order, "UNKNOWN", null, 1);
        assertTrue(finalization.finish(reservation, order, unknown, "unknown-check").processing());
        var wrong = new OrderGateway.Payment(UUID.randomUUID(), order, "CREATED", null, 2);
        var failure = assertThrows(CreationFailure.class,
                () -> finalization.finish(reservation, order, wrong, "mismatch-check"));
        assertEquals(CreationFailure.Reason.INVALID_RESPONSE, failure.reason());
        assertEquals("PROCESSING", repository.reserve(key).status());

        var checkout = new OrderGateway.Checkout("RAZORPAY", "rzp_test_fixture", "order_example", 10242, "INR");
        var ready = new OrderGateway.Payment(paymentOrder, order, "CREATED", checkout, 2);
        var result = finalization.finish(reservation, order, ready, "ready-check");
        assertEquals("PAYMENT_PENDING", result.status());
        assertEquals(checkout, result.checkout());
        assertEquals("COMPLETED", repository.reserve(key).status());
    }

    private void assertCounts(UUID order, int expected) throws Exception {
        String sql = """
                SELECT (SELECT count(*) FROM orders WHERE id = ?),
                       (SELECT count(*) FROM order_appreciator_details WHERE order_id = ?),
                       (SELECT count(*) FROM audit_logs WHERE entity_type = 'ORDER' AND entity_id = ?)
                """;
        try (var connection = DriverManager.getConnection(url, "order_migration", password);
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, order);
            statement.setObject(2, order);
            statement.setObject(3, order);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                for (int index = 1; index <= 3; index++) {
                    assertEquals(expected, rows.getInt(index));
                }
            }
        }
    }
}
