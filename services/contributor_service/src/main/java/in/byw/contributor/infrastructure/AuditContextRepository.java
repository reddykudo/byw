package in.byw.contributor.infrastructure;

import javax.sql.DataSource;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class AuditContextRepository {
    private final JdbcTemplate jdbc;

    AuditContextRepository(DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
    }

    void setPaymentAccountReason(String protectedReason) {
        jdbc.queryForObject("SELECT set_config('app.reason', ?, true)", String.class, protectedReason);
    }

    void setLocalActor(String actorType, String actorId, String requestId) {
        // The audit trigger runs on this connection. Local settings expire at transaction end.
        jdbc.queryForMap("""
                SELECT set_config('app.actor_type', ?, true) AS actor_type,
                       set_config('app.actor_id', ?, true) AS actor_id,
                       set_config('app.request_id', ?, true) AS request_id
                """, actorType, actorId, requestId == null ? "" : requestId);
    }
}
