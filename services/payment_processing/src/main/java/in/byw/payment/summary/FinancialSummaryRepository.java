package in.byw.payment.summary;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

@Repository
@Profile("sandbox")
class FinancialSummaryRepository implements FinancialLedger {

    // Keep a capture with an incomplete ledger visible so it cannot silently become zero earnings.
    private static final String CAPTURES = """
            SELECT p.order_id,
                sum(e.amount_in_minor_units) FILTER (WHERE e.entry_type='PLATFORM_COMMISSION') AS commission,
                sum(e.amount_in_minor_units) FILTER (WHERE e.entry_type='CONTRIBUTOR_ENTITLEMENT') AS entitlement,
                count(*) FILTER (WHERE t.transaction_type='PAYMENT_CAPTURE'
                    AND e.entry_type IN ('PLATFORM_COMMISSION','CONTRIBUTOR_ENTITLEMENT')) = 2
                AND bool_and(p.status='PAID' AND a.currency='INR' AND a.captured_at IS NOT NULL
                    AND t.order_id=p.order_id AND e.currency='INR') AS valid
            FROM payment_orders p
            JOIN payment_attempts a ON a.payment_order_id=p.id AND a.is_accepted AND a.status='CAPTURED'
            LEFT JOIN financial_transactions t ON t.payment_attempt_id=a.id
                AND t.transaction_type IN ('PAYMENT_CAPTURE','REFUND','CHARGEBACK','FINANCIAL_CORRECTION')
            LEFT JOIN financial_entries e ON e.financial_transaction_id=t.id
            WHERE p.contributor_id=?
            """;
    private static final String GROUP = " GROUP BY p.order_id";
    private final DataSource database;

    FinancialSummaryRepository(DataSource database) { this.database = database; }

    public List<Amounts> batch(UUID contributorId, List<UUID> ids) {
        String sql = CAPTURES + " AND p.order_id=ANY(?)" + GROUP;
        return query(sql, contributorId, ids, null, null);
    }

    public Amounts dashboard(UUID contributorId, Instant start, Instant end) {
        String period = start == null ? "" : " AND a.captured_at >= ? AND a.captured_at < ?";
        String sql = """
                SELECT NULL::uuid AS order_id, count(*) AS captures,
                    coalesce(sum(commission),0) AS commission, coalesce(sum(entitlement),0) AS entitlement,
                    count(*) FILTER (WHERE valid IS NOT TRUE)=0 AS valid
                FROM (
                """ + CAPTURES + period + GROUP + ") AS totals";
        return query(sql, contributorId, null, start, end).getFirst();
    }

    private List<Amounts> query(String sql, UUID contributorId, List<UUID> ids, Instant start, Instant end) {
        LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("layer","repository")
                .addKeyValue("batch", ids != null).log("Reading accepted capture ledger");
        try (var connection = database.getConnection()) {
            connection.setReadOnly(true);
            try (var statement = connection.prepareStatement(sql)) {
                statement.setQueryTimeout(3);
                statement.setObject(1, contributorId);
                if (ids != null) statement.setArray(2, connection.createArrayOf("uuid", ids.toArray()));
                if (start != null) {
                    statement.setTimestamp(2, Timestamp.from(start));
                    statement.setTimestamp(3, Timestamp.from(end));
                }
                List<Amounts> result = new ArrayList<>();
                try (var rows = statement.executeQuery()) {
                    while (rows.next()) result.add(read(rows, ids == null));
                }
                return result;
            }
        } catch (SQLException failure) {
            LoggerFactory.getLogger(getClass()).atWarn().addKeyValue("sqlState", failure.getSQLState())
                    .log("Financial summary read failed");
            throw new PaymentFailure("57014".equals(failure.getSQLState()) ? DEADLINE_EXCEEDED : SERVICE_UNAVAILABLE);
        }
    }

    private Amounts read(ResultSet row, boolean dashboard) throws SQLException {
        if (!row.getBoolean("valid")) throw new PaymentFailure(INTERNAL_ERROR);
        return new Amounts(row.getObject("order_id", UUID.class), dashboard ? row.getLong("captures") : 1,
                row.getBigDecimal("commission").longValueExact(), row.getBigDecimal("entitlement").longValueExact());
    }
}
