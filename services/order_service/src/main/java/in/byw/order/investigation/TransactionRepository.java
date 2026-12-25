package in.byw.order.investigation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class TransactionRepository {
    private final DataSource database;

    TransactionRepository(DataSource database) {
        this.database = database;
    }

    List<TransactionService.Order> search(UUID orderId, UUID contributorId, String status, int offset, int limit)
            throws SQLException {
        String sql = """
                SELECT id, contributor_id, status, item_name_snapshot, item_price_in_paise, commission_rate_bps,
                       commission_amount_in_paise, contributor_entitlement_in_paise, estimated_gateway_fee_in_paise,
                       estimated_gateway_tax_in_paise, total_payable_in_paise, last_applied_payment_revision,
                       created_at, expires_at, completed_at
                FROM orders WHERE (?::uuid IS NULL OR id = ?) AND (?::uuid IS NULL OR contributor_id = ?)
                  AND (? = 'ALL' OR status = ?)
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """;
        var orders = new ArrayList<TransactionService.Order>();
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            connection.setReadOnly(true);
            statement.setObject(1,orderId);
            statement.setObject(2,orderId);
            statement.setObject(3,contributorId);
            statement.setObject(4,contributorId);
            statement.setString(5,status);
            statement.setString(6,status);
            statement.setInt(7,limit);
            statement.setInt(8,offset);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    var completed = rows.getTimestamp("completed_at");
                    orders.add(new TransactionService.Order(rows.getObject(1,UUID.class), rows.getObject(2,UUID.class),
                            rows.getString(3), rows.getString(4), rows.getLong(5), rows.getInt(6), rows.getLong(7),
                            rows.getLong(8), rows.getLong(9), rows.getLong(10), rows.getLong(11), rows.getLong(12),
                            rows.getTimestamp(13).toInstant(), rows.getTimestamp(14).toInstant(),
                            completed == null ? null : completed.toInstant()));
                }
            }
        }
        return orders;
    }
}
