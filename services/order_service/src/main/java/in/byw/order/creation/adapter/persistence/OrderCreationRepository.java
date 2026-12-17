package in.byw.order.creation.adapter.persistence;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.creation.application.OrderPreparation;
import in.byw.order.creation.application.OrderStore;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
public class OrderCreationRepository implements OrderStore {
    private static final Logger logger = LoggerFactory.getLogger(OrderCreationRepository.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "createOrder")
                .addKeyValue("step", step).log("order_step");
    }

    private final DataSource database;
    private final OrderPreparation preparation;

    OrderCreationRepository(DataSource database, OrderPreparation preparation) {
        this.database = database;
        this.preparation = preparation;
    }

    private record Commission(UUID id, int rate) {}

    // T1 commits before eligibility or price estimation. A duplicate never resumes provider creation.
    @Override
    public Reservation reserve(UUID key) {
        step("reserveKey");
        String insert = """
                INSERT INTO idempotency_keys (id, idempotency_key, operation)
                VALUES (?, ?, 'CREATE_ORDER')
                ON CONFLICT (operation, idempotency_key) DO NOTHING
                """;
        String select = """
                SELECT id, order_id, status FROM idempotency_keys
                WHERE operation = 'CREATE_ORDER' AND idempotency_key = ?
                """;
        try (var connection = database.getConnection()) {
            UUID reservationId = UUID.randomUUID();
            try (var statement = connection.prepareStatement(insert)) {
                statement.setObject(1, reservationId);
                statement.setObject(2, key);
                if (statement.executeUpdate() == 1) {
                    step("reserved");
                    return new Reservation(reservationId, null, "PROCESSING", false);
                }
            }
            try (var statement = connection.prepareStatement(select)) {
                statement.setObject(1, key);
                try (var rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        throw new IllegalStateException("Reservation missing after conflict");
                    }
                    step("duplicate");
                    return new Reservation(rows.getObject("id", UUID.class), rows.getObject("order_id", UUID.class),
                            rows.getString("status"), true);
                }
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "databaseFailure").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
    }

    @Override
    public CreatedOrder create(Creation creation) {
        try (var connection = database.getConnection()) {
            step("begin");
            connection.setAutoCommit(false);
            try {
                step("lockReservation");
                lockReservation(connection, creation.reservationId());
                step("lockItem");
                AppreciationItem item = lockItem(connection, creation.request().appreciationItemId());
                if (item.priceInPaise() != creation.quote().priceInPaise()) {
                    // The caller must obtain a fresh estimate after releasing the item lock.
                    step("priceChanged");
                    throw new CatalogueChanged();
                }
                step("lockCommission");
                Commission commission = lockCommission(connection);
                step("calculateSnapshot");
                var snapshot = preparation.snapshot(creation.request(), creation.quote(), commission.rate());
                step("setAuditContext");
                setAuditContext(connection, creation.requestId());
                step("insertOrder");
                insertOrder(connection, creation, item, commission.id(), snapshot);
                if (creation.details().isPresent()) {
                    step("insertDetails");
                    insertDetails(connection, creation.orderId(), creation.details().get());
                }
                step("associateReservation");
                associate(connection, creation);
                connection.commit();
                logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "committed").log("order_step");
                return new CreatedOrder(creation.orderId(), creation.contributorId(), creation.paymentAccountId(),
                        item, snapshot);
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "rolledBack").log("order_step");
                throw failure;
            }
        } catch (SQLException failure) {
            logger.atError().addKeyValue("layer", "repository").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", "databaseFailure").addKeyValue("sqlState", failure.getSQLState()).log("order_step");
            // An ambiguous commit must be recovered by key lookup, never by a fresh insert.
            throw new CreationFailure(CreationFailure.Reason.UNAVAILABLE);
        }
    }


    private void lockReservation(Connection connection, UUID reservationId) throws SQLException {
        String sql = """
                SELECT id FROM idempotency_keys
                WHERE id = ? AND operation = 'CREATE_ORDER' AND status = 'PROCESSING'
                  AND order_id IS NULL AND version = 0 FOR UPDATE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, reservationId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new CreationFailure(CreationFailure.Reason.CONFLICT);
                }
            }
        }
    }

    private AppreciationItem lockItem(Connection connection, UUID itemId) throws SQLException {
        String sql = """
                SELECT name, icon, price_in_paise FROM appreciation_items
                WHERE id = ? AND is_active AND deleted_at IS NULL FOR SHARE
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, itemId);
            try (var rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new CreationFailure(CreationFailure.Reason.NOT_FOUND);
                }
                return new AppreciationItem(itemId, rows.getString("name"), rows.getString("icon"),
                        rows.getLong("price_in_paise"));
            }
        }
    }

    private Commission lockCommission(Connection connection) throws SQLException {
        try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock_shared(10001)")) {
            lock.execute();
        }
        String sql = "SELECT id, commission_rate_bps FROM commission_configs WHERE is_active FOR SHARE";
        try (var statement = connection.prepareStatement(sql);
             var rows = statement.executeQuery()) {
            if (!rows.next()) {
                throw new IllegalStateException("Active commission required");
            }
            return new Commission(rows.getObject("id", UUID.class), rows.getInt("commission_rate_bps"));
        }
    }

    private void setAuditContext(Connection connection, String requestId) throws SQLException {
        String sql = """
                SELECT set_config('app.actor_type', 'APPRECIATOR', true),
                       set_config('app.actor_id', 'ANONYMOUS', true),
                       set_config('app.request_id', ?, true)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setString(1, requestId);
            statement.execute();
        }
    }

    private void insertOrder(Connection connection, Creation creation, AppreciationItem item,
                             UUID configId, OrderPreparation.Snapshot snapshot) throws SQLException {
        String sql = """
                INSERT INTO orders (id, contributor_id, appreciation_item_id, item_name_snapshot,
                    item_price_in_paise, commission_config_id, commission_rate_bps, commission_amount_in_paise,
                    contributor_entitlement_in_paise, estimated_gateway_fee_in_paise, estimated_gateway_tax_in_paise,
                    total_payable_in_paise, created_at, expires_at, updated_at, payment_account_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, creation.orderId());
            statement.setObject(2, creation.contributorId());
            statement.setObject(3, item.id());
            statement.setString(4, item.name());
            statement.setLong(5, item.priceInPaise());
            statement.setObject(6, configId);
            statement.setInt(7, snapshot.commissionRateBps());
            statement.setLong(8, snapshot.commissionAmountInPaise());
            statement.setLong(9, snapshot.contributorEntitlementInPaise());
            statement.setLong(10, snapshot.pricing().estimatedGatewayFeeInPaise());
            statement.setLong(11, snapshot.pricing().estimatedGatewayTaxInPaise());
            statement.setLong(12, snapshot.pricing().totalPayableInPaise());
            statement.setTimestamp(13, Timestamp.from(snapshot.createdAt()));
            statement.setTimestamp(14, Timestamp.from(snapshot.expiresAt()));
            statement.setTimestamp(15, Timestamp.from(snapshot.createdAt()));
            statement.setObject(16, creation.paymentAccountId());
            statement.executeUpdate();
        }
    }

    private void insertDetails(Connection connection, UUID orderId, OrderPreparation.Details details) throws SQLException {
        String sql = """
                INSERT INTO order_appreciator_details (id, order_id, name_encrypted, phone_encrypted,
                    message_encrypted, sharing_consent, whatsapp_consent, consent_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, UUID.randomUUID());
            statement.setObject(2, orderId);
            statement.setBytes(3, details.name());
            statement.setBytes(4, details.phone());
            statement.setBytes(5, details.message());
            statement.setBoolean(6, details.sharingConsent());
            statement.setBoolean(7, details.whatsappConsent());
            statement.setString(8, details.consentVersion());
            statement.executeUpdate();
        }
    }

    private void associate(Connection connection, Creation creation) throws SQLException {
        String sql = """
                UPDATE idempotency_keys SET order_id = ?, updated_at = clock_timestamp(), version = version + 1
                WHERE id = ? AND version = 0 AND order_id IS NULL AND status = 'PROCESSING'
                """;
        try (var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, creation.orderId());
            statement.setObject(2, creation.reservationId());
            if (statement.executeUpdate() != 1) {
                throw new IllegalStateException("Lost order reservation");
            }
        }
    }
}
