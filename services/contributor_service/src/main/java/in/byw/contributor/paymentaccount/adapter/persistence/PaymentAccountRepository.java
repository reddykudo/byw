package in.byw.contributor.paymentaccount.adapter.persistence;

import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.paymentaccount.application.PaymentAccounts;
import in.byw.contributor.paymentaccount.domain.PaymentAccount;
import in.byw.contributor.eligibility.application.EligibilityLookup.Candidate;
import in.byw.contributor.eligibility.application.PaymentEligibilityService;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class PaymentAccountRepository implements PaymentAccounts {
    private static final String MASKED = """
            a.id, a.account_number_last_four, a.ifsc_code, a.bank_name, a.verification_status, a.status,
            a.verified_at, a.activated_at, a.deactivated_at, a.created_at, a.updated_at
            """;
    // Bind a decision to both the reviewed row and the destination it could replace.
    private static final String REVISION = """
            concat_ws(':', c.version, a.id, a.version, current_account.id, current_account.version)
            """;
    private static final String REVIEW_FROM = """
            FROM contributor_payment_accounts a
            JOIN contributors c ON c.id = a.contributor_id AND c.deleted_at IS NULL
            JOIN LATERAL (
                SELECT id, status, verification_status, version, account_number_last_four
                FROM contributor_payment_accounts
                WHERE contributor_id = c.id AND deleted_at IS NULL
                ORDER BY (status = 'ACTIVE') DESC, created_at DESC, id DESC LIMIT 1
            ) current_account ON true
            WHERE a.deleted_at IS NULL
            """;
    private final JdbcTemplate jdbc;

    @Override
    public String revision(UUID contributorId, UUID paymentAccountId) {
        return jdbc.queryForObject("SELECT " + REVISION + REVIEW_FROM + " AND c.id = ? AND a.id = ?",
                String.class, contributorId, paymentAccountId);
    }

    @Override
    public List<ReviewRow> queue(String username, String filter, int offset, int limit) {
        String sql = "SELECT " + MASKED + ", " + REVISION + """
                AS revision, c.id AS contributor_id, c.username, c.status AS contributor_status,
                current_account.id AS candidate_id, current_account.status AS candidate_status,
                current_account.verification_status AS candidate_verification,
                CASE WHEN current_account.status = 'ACTIVE' THEN current_account.account_number_last_four END AS active_digits
                """ + REVIEW_FROM + """
                AND (? = '' OR c.username = ?)
                AND (? = 'ALL' OR a.status = ? OR a.verification_status = ?)
                ORDER BY a.created_at, a.id LIMIT ? OFFSET ?
                """;
        return jdbc.query(sql, (rows, index) -> {
            var candidate = new Candidate(rows.getObject("contributor_id", UUID.class), rows.getString("username"),
                    null, rows.getString("contributor_status"), rows.getObject("candidate_id", UUID.class),
                    rows.getString("candidate_verification"), rows.getString("candidate_status"));
            String reason = PaymentEligibilityService.ineligibilityReason(candidate);
            return new ReviewRow(candidate.contributorId(), candidate.username(), candidate.contributorStatus(),
                    masked(rows), rows.getString("revision"), rows.getString("active_digits"), reason == null, reason);
        }, username, username, filter, filter, filter, limit, offset);
    }

    PaymentAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String lockContributor(UUID contributorId) {
        return jdbc.query("SELECT status FROM contributors WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
                rows -> {
                    if (!rows.next()) throw new ContributorFailure.NotFound();
                    return rows.getString("status");
                }, contributorId);
    }

    @Override
    public void insert(Submission account) {
        Timestamp createdAt = Timestamp.from(account.createdAt());
        jdbc.update("""
                INSERT INTO contributor_payment_accounts
                    (id, contributor_id, account_holder_name_encrypted, account_number_encrypted,
                     account_number_last_four, ifsc_code, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, account.paymentAccountId(), account.contributorId(), account.encryptedHolder(),
                account.encryptedNumber(), account.lastFour(), account.ifscCode(), createdAt, createdAt);
    }

    @Override
    public History history(UUID contributorId) {
        String sql = "SELECT c.status AS contributor_status, " + MASKED + """
                FROM contributors c LEFT JOIN contributor_payment_accounts a
                  ON a.contributor_id = c.id AND a.deleted_at IS NULL
                WHERE c.id = ? AND c.deleted_at IS NULL AND c.status IN ('ACTIVE','INACTIVE')
                ORDER BY a.created_at DESC, a.id DESC
                """;
        return jdbc.query(sql, rows -> {
            if (!rows.next()) throw new ContributorFailure.Unauthenticated();
            String status = rows.getString("contributor_status");
            List<PaymentAccount> accounts = new ArrayList<>();
            do {
                if (rows.getObject("id") != null) accounts.add(masked(rows));
            } while (rows.next());
            return new History(status, List.copyOf(accounts));
        }, contributorId);
    }

    @Override
    public PaymentAccount lockAccount(UUID contributorId, UUID paymentAccountId) {
        return jdbc.query("SELECT " + MASKED + """
                FROM contributor_payment_accounts a
                WHERE a.contributor_id = ? AND a.id = ? AND a.deleted_at IS NULL FOR UPDATE
                """, rows -> {
            if (!rows.next()) throw new ContributorFailure.NotFound();
            return masked(rows);
        }, contributorId, paymentAccountId);
    }

    @Override
    public void deactivatePrevious(UUID contributorId, UUID paymentAccountId, Instant now) {
        Timestamp time = Timestamp.from(now);
        jdbc.update("""
                UPDATE contributor_payment_accounts
                SET status = 'INACTIVE', deactivated_at = ?, updated_at = ?, version = version + 1
                WHERE contributor_id = ? AND id <> ? AND status = 'ACTIVE' AND deleted_at IS NULL
                """, time, time, contributorId, paymentAccountId);
    }

    @Override
    public PaymentAccount update(UUID contributorId, UUID paymentAccountId, String verificationStatus,
                                 String status, Instant now) {
        Timestamp time = Timestamp.from(now);
        String sql = """
                UPDATE contributor_payment_accounts AS a
                SET verification_status = ?, status = ?, updated_at = ?, version = version + 1,
                    verified_at = CASE WHEN ? = 'VERIFIED' THEN coalesce(verified_at, ?) ELSE NULL END,
                    activated_at = CASE WHEN ? = 'ACTIVE' THEN ? ELSE activated_at END,
                    deactivated_at = CASE WHEN ? = 'ACTIVE' THEN NULL WHEN status = 'ACTIVE' THEN ? ELSE deactivated_at END
                WHERE contributor_id = ? AND id = ? AND deleted_at IS NULL
                RETURNING
                """ + MASKED;
        return jdbc.query(sql, rows -> {
            if (!rows.next()) throw new ContributorFailure.Conflict();
            return masked(rows);
        }, verificationStatus, status, time, verificationStatus, time, status, time, status, time,
                contributorId, paymentAccountId);
    }

    private PaymentAccount masked(ResultSet rows) throws SQLException {
        return new PaymentAccount(rows.getObject("id", UUID.class), rows.getString("account_number_last_four"),
                rows.getString("ifsc_code"), rows.getString("bank_name"), rows.getString("verification_status"),
                rows.getString("status"), timestamp(rows, "verified_at"), timestamp(rows, "activated_at"),
                timestamp(rows, "deactivated_at"), timestamp(rows, "created_at"), timestamp(rows, "updated_at"));
    }

    private Instant timestamp(ResultSet rows, String column) throws SQLException {
        Timestamp value = rows.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
