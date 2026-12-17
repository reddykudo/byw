package in.byw.contributor.auth.adapter.persistence;

import in.byw.contributor.auth.application.SessionAccess;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class ContributorSessionRepository implements SessionAccess {
    private static final Logger logger = LoggerFactory.getLogger(ContributorSessionRepository.class);

    private final JdbcTemplate jdbc;

    ContributorSessionRepository(DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public boolean contributorMayUseSession(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "contributorMayUseSession")
                .addKeyValue("step", "started").log("session_access_query_started");
        Boolean allowed = jdbc.query("""
                SELECT EXISTS (
                    SELECT 1 FROM contributors
                     WHERE id = ? AND deleted_at IS NULL AND status IN ('ACTIVE', 'INACTIVE')
                       AND EXISTS (SELECT 1 FROM contributor_credentials credential
                                    WHERE credential.contributor_id = contributors.id
                                      AND credential.deleted_at IS NULL)
                )
                """, result -> result.next() && result.getBoolean(1), contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "contributorMayUseSession")
                .addKeyValue("step", "completed").log("session_access_query_completed");
        return Boolean.TRUE.equals(allowed);
    }
}
