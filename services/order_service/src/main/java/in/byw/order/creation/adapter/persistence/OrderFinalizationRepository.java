package in.byw.order.creation.adapter.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.FinalizationStore;
import in.byw.order.creation.application.OrderGateway;
import in.byw.order.creation.domain.PaymentDecision.LockedOrder;
import in.byw.order.creation.domain.PaymentDecision;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
public class OrderFinalizationRepository implements FinalizationStore {
    private static final Logger logger = LoggerFactory.getLogger(OrderFinalizationRepository.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "finalizeOrder")
                .addKeyValue("step", step).log("order_step");
    }

    private final DataSource database;
    private final Clock clock;

    OrderFinalizationRepository(DataSource database, Clock clock) {
        this.database = database;
        this.clock = clock;
    }


    @Override
    public void failBeforeCreation(UUID reservationId) {
        step("markReservationFailed");
        String sql = """
                UPDATE idempotency_keys SET status = 'FAILED', version = version + 1, updated_at = clock_timestamp()
                WHERE id = ? AND operation = 'CREATE_ORDER' AND order_id IS NULL
                  AND status = 'PROCESSING' AND version = 0
                """;
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, reservationId);
            statement.executeUpdate();
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", "finalizeOrder")
                    .addKeyValue("step", "databaseFailure").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
    }

    @Override
    public FinalState finish(UUID reservationId, UUID orderId, OrderGateway.Payment payment, String requestId) {
        try (var connection = database.getConnection()) {
            step("begin");
            connection.setAutoCommit(false);
            try {
                step("lockReservation");
                lockReservation(connection, reservationId, orderId);
                step("lockOrder");
                LockedOrder order = lockOrder(connection, orderId);
                step("checkAssociation");
                if (!orderId.equals(payment.orderId()) || (order.paymentOrderId() != null
                        && !order.paymentOrderId().equals(payment.paymentOrderId()))) {
                    throw new CreationFailure(CreationFailure.Reason.INVALID_RESPONSE);
                }
                step("evaluateRevisionAndExpiry");
                var decision = PaymentDecision.decide(order, payment.paymentRevision(), payment.checkout() != null,
                        "UNKNOWN".equals(payment.status()), clock.instant());
                if (decision.bindPayment()) {
                    step("bindPayment");
                    bind(connection, payment, decision.status(), requestId);
                }
                if (!decision.processing()) {
                    step("completeReservation");
                    complete(connection, reservationId);
                }
                connection.commit();
                logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "finalizeOrder")
                    .addKeyValue("step", "committed").log("order_step");
                return new FinalState(decision.status(), decision.showCheckout() ? payment.checkout() : null,
                        decision.processing());
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "finalizeOrder")
                    .addKeyValue("step", "rolledBack").log("order_step");
                throw failure;
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", "finalizeOrder")
                    .addKeyValue("step", "databaseFailure").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
    }

    private void lockReservation(Connection connection, UUID reservationId, UUID orderId) throws SQLException {
        String sql = """
                SELECT id FROM idempotency_keys WHERE id = ? AND order_id = ? AND operation = 'CREATE_ORDER'
                AND version = 1 AND status = 'PROCESSING' FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, reservationId);
            statement.setObject(2, orderId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new CreationFailure(CreationFailure.Reason.CONFLICT);
                }
            }
        }
    }

    private LockedOrder lockOrder(Connection connection, UUID orderId) throws SQLException {
        String sql = """
                SELECT payment_order_id, last_applied_payment_revision, status, expires_at
                FROM orders WHERE id = ? FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new IllegalStateException("Missing reserved order");
                }
                return new LockedOrder(rows.getObject(1, UUID.class), rows.getLong(2),
                        rows.getString(3), rows.getTimestamp(4).toInstant());
            }
        }
    }

    private void bind(Connection connection, OrderGateway.Payment payment, String status, String requestId)
            throws SQLException {
        step("setAuditContext");
        String context = """
                SELECT set_config('app.actor_type', 'SYSTEM', true),
                       set_config('app.actor_id', 'Order', true), set_config('app.request_id', ?, true)
                """;
        try (var statement = connection.prepareStatement(context)) {
            statement.setString(1, requestId);
            statement.execute();
        }
        String sql = """
                UPDATE orders SET payment_order_id = ?, last_applied_payment_revision = ?, status = ?,
                    updated_at = clock_timestamp(), version = version + 1 WHERE id = ?
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, payment.paymentOrderId());
            statement.setLong(2, payment.paymentRevision());
            statement.setString(3, status);
            statement.setObject(4, payment.orderId());
            statement.executeUpdate();
        }
    }

    private void complete(Connection connection, UUID reservationId) throws SQLException {
        String sql = """
                UPDATE idempotency_keys SET status = 'COMPLETED', updated_at = clock_timestamp(),
                    version = version + 1 WHERE id = ?
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, reservationId);
            statement.executeUpdate();
        }
    }
}
