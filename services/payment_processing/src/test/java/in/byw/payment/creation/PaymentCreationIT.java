package in.byw.payment.creation;

import java.sql.DriverManager;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentCreationIT {
    @Test
    void fencesStaleFinalizersAndNeverReplaysUnknownOrders() throws Exception {
        assertEquals("disposable-ci", System.getenv("PAYMENT_TEST_CLUSTER"));
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(
                System.getenv("PAYMENT_TEST_JDBC_URL"), "payment_runtime", System.getenv("PAYMENT_TEST_PASSWORD")));
        var repository = new PaymentCreationRepository(database, Clock.systemUTC());
        var pricing = new PaymentOrderRequest.Pricing(10000, 1000, 9000, 205, 37, 10242, "INR");
        for (boolean unknown : new boolean[]{true, false}) {
            var order = new PaymentOrderRequest(UUID.randomUUID(), UUID.randomUUID(), pricing, Instant.now().plusSeconds(600));
            var claim = repository.reserveAndClaim(order, "fixture");
            var stale = new PaymentCreationRepository.Claim(claim.paymentOrderId(), 0);
            assertThrows(ResponseStatusException.class, () -> repository.finish(stale, "order_stale", "fixture"));
            assertEquals(2, repository.finish(claim, unknown ? null : "order_fixture", "fixture"));
            assertThrows(ResponseStatusException.class, () -> repository.reserveAndClaim(order, "duplicate"));
            assertThrows(ResponseStatusException.class, () -> repository.finish(claim, "order_late", "fixture"));
            try (var connection = database.getConnection();
                 var statement = connection.prepareStatement("""
                         SELECT aggregate.status, reservation.status, aggregate.creation_attempt_count,
                                (SELECT count(*) FROM payment_events WHERE payment_order_id = aggregate.id),
                                (SELECT count(*) FROM payment_attempts WHERE payment_order_id = aggregate.id)
                         FROM payment_orders aggregate
                         JOIN idempotency_keys reservation ON reservation.payment_order_id = aggregate.id
                         WHERE aggregate.id = ?
                         """)) {
                statement.setObject(1, claim.paymentOrderId());
                try (var rows = statement.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(unknown ? "UNKNOWN" : "CREATED", rows.getString(1));
                    assertEquals(unknown ? "PROCESSING" : "COMPLETED", rows.getString(2));
                    assertEquals(1, rows.getInt(3));
                    assertEquals(3, rows.getInt(4));
                    assertEquals(0, rows.getInt(5));
                }
            }
        }
    }
}
