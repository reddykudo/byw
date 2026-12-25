package in.byw.order.catalogue.adapter.persistence;

import in.byw.order.catalogue.application.PricingService.*;
import java.sql.*;
import java.util.ArrayList;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
public class PricingRepository implements Store {
    private final DataSource database;
    private final String operator;

    public PricingRepository(DataSource database, @Value("${ORDER_OPERATOR_ID:}") String operator) {
        this.database = database;
        this.operator = operator;
    }

    public Pricing read() {
        var items = new ArrayList<Item>();
        var rates = new ArrayList<Rate>();
        try (var connection = database.getConnection(); var statement = connection.createStatement()) {
            try (var rows = statement.executeQuery("""
                    SELECT id,name,icon,price_in_paise,is_active,version FROM appreciation_items
                    WHERE deleted_at IS NULL ORDER BY is_active DESC, lower(name), id
                    """)) {
                while (rows.next()) items.add(new Item(rows.getObject(1,UUID.class), rows.getString(2),
                        rows.getString(3), rows.getLong(4), rows.getBoolean(5), rows.getLong(6)));
            }
            try (var rows = statement.executeQuery("""
                    SELECT id,commission_rate_bps,effective_from,effective_until FROM commission_configs
                    ORDER BY is_active DESC,effective_from DESC,id
                    """)) {
                while (rows.next()) {
                    Timestamp end = rows.getTimestamp(4);
                    rates.add(new Rate(rows.getObject(1,UUID.class), rows.getInt(2),
                            rows.getTimestamp(3).toInstant(), end == null ? null : end.toInstant()));
                }
            }
            return new Pricing(items,rates);
        } catch (SQLException failure) {
            throw new Unavailable();
        }
    }

    public UUID save(UUID itemId, ItemInput input) {
        return write(input.reason(), "SELECT operator_item(?,?,?,?,?,?)", itemId, input.version(),
                input.name(), input.icon(), input.priceInPaise(), input.active());
    }

    public UUID replace(RateInput input) {
        return write(input.reason(), "SELECT operator_commission(?,?)", input.expectedId(), input.commissionRateBps());
    }

    private UUID write(String reason, String sql, Object... parameters) {
        try (var connection = database.getConnection()) {
            connection.setAutoCommit(false);
            try (var context = connection.prepareStatement("""
                    SELECT set_config('app.actor_type','OPERATOR',true),set_config('app.actor_id',?,true),
                           set_config('app.request_id',?,true),set_config('app.reason',?,true)
                    """); var command = connection.prepareStatement(sql)) {
                context.setString(1,operator);
                context.setString(2,MDC.get("requestId"));
                context.setString(3,reason.strip());
                context.execute();
                for (int index = 0; index < parameters.length; index++) command.setObject(index+1,parameters[index]);
                try (var rows = command.executeQuery()) {
                    rows.next();
                    UUID id = rows.getObject(1,UUID.class);
                    if (id == null) throw new Conflict();
                    connection.commit();
                    return id;
                }
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            if ("23505".equals(failure.getSQLState())) throw new Conflict();
            throw new Unavailable();
        }
    }
}
