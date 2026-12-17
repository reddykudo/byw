package in.byw.contributor.eligibility.adapter.persistence;

import in.byw.contributor.eligibility.application.EligibilityLookup;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class PaymentEligibilityRepository implements EligibilityLookup {
    private final JdbcTemplate jdbc;

    PaymentEligibilityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Candidate> find(String username, UUID contributorId) {
        // A pending replacement must never hide the existing active account.
        String sql = """
                SELECT c.id, c.username, c.full_name, c.status, a.id, a.verification_status, a.status
                FROM contributors c
                LEFT JOIN LATERAL (
                    SELECT id, verification_status, status FROM contributor_payment_accounts
                    WHERE contributor_id = c.id AND deleted_at IS NULL
                    ORDER BY (status = 'ACTIVE') DESC, created_at DESC, id DESC LIMIT 1
                ) a ON true
                WHERE c.deleted_at IS NULL AND
                """ + (username == null ? "c.id = ?" : "c.username = ?");
        return jdbc.query(sql, rows -> {
            if (!rows.next()) return Optional.empty();
            return Optional.of(new Candidate(rows.getObject(1, UUID.class), rows.getString(2),
                    rows.getString(3), rows.getString(4), rows.getObject(5, UUID.class),
                    rows.getString(6), rows.getString(7)));
        }, username == null ? contributorId : username);
    }
}
