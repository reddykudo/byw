package in.byw.contributor.auth.adapter.persistence;

import in.byw.contributor.auth.application.ContributorCredentials;
import in.byw.contributor.privacy.ContactLookup;
import in.byw.contributor.auth.domain.LoginPolicy.FailedLogin;
import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class ContributorCredentialRepository implements ContributorCredentials {
    private static final Logger logger = LoggerFactory.getLogger(ContributorCredentialRepository.class);

    private final JdbcTemplate jdbc;
    private final ContactLookup lookup;

    ContributorCredentialRepository(DataSource dataSource, ContactLookup lookup) {
        this.lookup = lookup;
        jdbc = new JdbcTemplate(dataSource);
    }

    @Override
    public Credential lockByEmail(String email) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "lockByEmail")
                .addKeyValue("step", "started").log("credential_lock_query_started");
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "lockByEmail")
                .addKeyValue("step", "preparing_lookup").log("contributor_step");
        byte[] emailHash = lookup.email(email);
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "lockByEmail")
                .addKeyValue("step", "locking_credentials").log("contributor_step");
        List<Credential> matches = jdbc.query("""
                SELECT contributor.id, contributor.status, contributor.deleted_at,
                       credential.password_hash, credential.failed_login_attempts,
                       credential.locked_until, credential.must_change_password
                  FROM contributors contributor
                  JOIN contributor_credentials credential ON credential.contributor_id = contributor.id
                       AND credential.deleted_at IS NULL
                 WHERE contributor.email_lookup_hash = ?
                 FOR UPDATE OF credential
                """, (result, rowNumber) -> new Credential(result.getObject("id", UUID.class),
                result.getString("status"), instant(result.getTimestamp("deleted_at")), result.getString("password_hash"),
                result.getInt("failed_login_attempts"), instant(result.getTimestamp("locked_until")),
                result.getBoolean("must_change_password")), emailHash);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "lockByEmail")
                .addKeyValue("step", "completed").log("credential_lock_query_completed");
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    @Override
    public void recordFailedLogin(UUID contributorId, FailedLogin failure) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "recordFailedLogin")
                .addKeyValue("step", "started").log("login_failure_counter_update_started");
        Timestamp failedAt = Timestamp.from(failure.failedAt());
        Timestamp lockedUntil = failure.lockedUntil() == null ? null : Timestamp.from(failure.lockedUntil());
        int updated = jdbc.update("""
                UPDATE contributor_credentials
                   SET failed_login_attempts = ?, locked_until = ?, last_failed_login_at = ?,
                       updated_at = CURRENT_TIMESTAMP, version = version + 1
                 WHERE contributor_id = ? AND deleted_at IS NULL AND (locked_until IS NULL OR locked_until <= ?)
                """, failure.attempts(), lockedUntil, failedAt, contributorId, failedAt);
        if (updated != 1) throw new IllegalStateException("Locked credential unavailable");
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "recordFailedLogin")
                .addKeyValue("step", "completed").log("login_failure_counter_update_completed");
    }

    @Override
    public void recordSuccessfulLogin(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "recordSuccessfulLogin")
                .addKeyValue("step", "started").log("login_counter_reset_started");
        jdbc.update("""
                UPDATE contributor_credentials SET failed_login_attempts = 0, locked_until = NULL,
                       last_login_at = CURRENT_TIMESTAMP, updated_at = CURRENT_TIMESTAMP, version = version + 1
                 WHERE contributor_id = ? AND deleted_at IS NULL
                """, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "recordSuccessfulLogin")
                .addKeyValue("step", "completed").log("login_counter_reset_completed");
    }

    @Override
    public String passwordHash(UUID contributorId) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "passwordHash")
                .addKeyValue("step", "started").log("password_lock_query_started");
        String hash = jdbc.query("SELECT password_hash FROM contributor_credentials "
                        + "WHERE contributor_id=? AND deleted_at IS NULL FOR UPDATE",
                result -> result.next() ? result.getString(1) : null, contributorId);
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "passwordHash")
                .addKeyValue("step", "completed").log("password_lock_query_completed");
        return hash;
    }

    @Override
    public void updatePasswordAndRevokeSessions(UUID contributorId, String encodedPassword) {
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updatePasswordAndRevokeSessions")
                .addKeyValue("step", "started").log("password_and_session_update_started");
        int updated = jdbc.update("""
                UPDATE contributor_credentials SET password_hash=?, password_changed_at=CURRENT_TIMESTAMP,
                       must_change_password=false, failed_login_attempts=0, locked_until=NULL,
                       updated_at=CURRENT_TIMESTAMP, version=version+1
                 WHERE contributor_id=? AND deleted_at IS NULL
                """, encodedPassword, contributorId);
        if (updated != 1) throw new IllegalStateException("Contributor credential disappeared during password change");
        logger.atDebug().addKeyValue("layer", "repository").addKeyValue("operation", "updatePasswordAndRevokeSessions")
                .addKeyValue("step", "revoking_sessions").log("contributor_step");
        jdbc.update("DELETE FROM spring_session WHERE principal_name = ?", contributorId.toString());
        logger.atInfo().addKeyValue("layer", "repository").addKeyValue("operation", "updatePasswordAndRevokeSessions")
                .addKeyValue("step", "completed").log("password_and_session_update_completed");
    }

    private static java.time.Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
