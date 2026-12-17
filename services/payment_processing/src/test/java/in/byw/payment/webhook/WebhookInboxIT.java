package in.byw.payment.webhook;

import java.sql.DriverManager;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import in.byw.payment.application.PaymentFailure;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebhookInboxIT {
    @Test
    @Timeout(20)
    void concurrentRedeliveryCommitsOnceAndRejectsChangedEvidence() throws Exception {
        assertEquals("disposable-ci", System.getenv("PAYMENT_TEST_CLUSTER"));
        DataSource database = mock(DataSource.class);
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(
                System.getenv("PAYMENT_TEST_JDBC_URL"), "payment_runtime", System.getenv("PAYMENT_TEST_PASSWORD")));
        var inbox = new WebhookInbox(database, JsonMapper.builder().build());
        var event = new WebhookInbox.Event("payment.captured", "order_fixture", "pay_fixture", 100, "INR", "captured");
        String id = UUID.randomUUID().toString();
        var barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                inbox.receive(id, event, "first");
                return true;
            });
            var second = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                inbox.receive(id, event, "second");
                return true;
            });
            assertTrue(first.get(10, TimeUnit.SECONDS));
            assertTrue(second.get(10, TimeUnit.SECONDS));
        }

        var timed = new WebhookInbox.Event("payment.captured", "order_fixture", "pay_fixture",
                100, "INR", "captured", 1700000000L);
        inbox.receive(id, timed, "legacyReplay");
        String timedId = UUID.randomUUID().toString();
        inbox.receive(timedId, timed, "initial");
        inbox.receive(timedId, timed, "replay");
        assertThrows(PaymentFailure.class, () -> inbox.receive(timedId, event, "missingTime"));
        var conflict = new WebhookInbox.Event("payment.captured", "order_fixture", "pay_fixture", 200, "INR", "captured");
        assertEquals(PaymentFailure.Reason.CONFLICT, assertThrows(PaymentFailure.class,
                () -> inbox.receive(id, conflict, "third")).reason());
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT status, version, payload->>'amountInMinorUnits' FROM webhook_events
                     WHERE provider_event_id = ?
                     """)) {
            statement.setString(1, id);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                assertEquals("PENDING", rows.getString(1));
                assertEquals(0, rows.getLong(2));
                assertEquals("100", rows.getString(3));
                assertFalse(rows.next());
            }
        }
    }
}
