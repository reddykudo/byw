package in.byw.contributor.operator.adapter.persistence;

import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.operator.application.OperatorStore;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
@Profile("sandbox")
class OperatorRepository implements OperatorStore {
    private static final String SELECT = """
            SELECT id, username, full_name, category_id, status, version
            FROM contributors WHERE deleted_at IS NULL
            """;
    private static final RowMapper<Contributor> ROW = (row, index) -> new Contributor(
            row.getObject("id", UUID.class), row.getString("username"), row.getString("full_name"),
            row.getObject("category_id", UUID.class), row.getString("status"), row.getLong("version"));

    private final JdbcTemplate jdbc;

    OperatorRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Category> categories() {
        return jdbc.query("""
                SELECT id, name FROM contributor_categories WHERE is_active AND deleted_at IS NULL ORDER BY name
                """, (row, index) -> new Category(row.getObject("id", UUID.class), row.getString("name")));
    }

    public List<Contributor> search(String prefix, int offset) {
        return jdbc.query(SELECT + " AND username LIKE ? ORDER BY username LIMIT 21 OFFSET ?", ROW, prefix + "%", offset);
    }

    public Contributor find(UUID id, boolean lock) {
        var rows = jdbc.query(SELECT + " AND id=?" + (lock ? " FOR UPDATE" : ""), ROW, id);
        if (rows.isEmpty()) throw new ContributorFailure.NotFound();
        return rows.getFirst();
    }

    public void create(UUID id, String name, String username, UUID category, Contacts contacts, String hash) {
        int created = jdbc.update("""
                INSERT INTO contributors(id, full_name, username, category_id, email_encrypted, email_lookup_hash,
                    primary_phone_encrypted, primary_phone_lookup_hash, secondary_phone_encrypted)
                SELECT ?, ?, ?, id, ?, ?, ?, ?, ? FROM contributor_categories
                WHERE id=? AND is_active AND deleted_at IS NULL ON CONFLICT DO NOTHING
                """, id, name, username, contacts.email(), contacts.emailHash(), contacts.primary(),
                contacts.primaryHash(), contacts.secondary(), category);
        if (created != 1) throw new ContributorFailure.Conflict();
        jdbc.update("INSERT INTO contributor_credentials(id, contributor_id, password_hash) VALUES (?, ?, ?)",
                UUID.randomUUID(), id, hash);
    }

    public void profile(UUID id, String key, String biography) {
        jdbc.update("""
                INSERT INTO contributor_profiles(id, contributor_id, profile_picture_key, biography) VALUES (?, ?, ?, ?)
                """, UUID.randomUUID(), id, key, biography);
    }

    public void edit(UUID id, String name, UUID category) {
        if (jdbc.update("""
                UPDATE contributors SET full_name=?, category_id=?, updated_at=now(), version=version+1
                WHERE id=? AND EXISTS (SELECT 1 FROM contributor_categories WHERE id=? AND is_active AND deleted_at IS NULL)
                """, name, category, id, category) != 1) throw new ContributorFailure.Conflict();
    }

    public void status(UUID id, String status) {
        jdbc.update("UPDATE contributors SET status=?, updated_at=now(), version=version+1 WHERE id=?", status, id);
    }

    public void reset(UUID id, String hash) {
        if (jdbc.update("""
                UPDATE contributor_credentials SET password_hash=?, password_changed_at=now(), failed_login_attempts=0,
                    locked_until=NULL, updated_at=now(), version=version+1
                WHERE contributor_id=? AND deleted_at IS NULL
                """, hash, id) != 1) throw new ContributorFailure.Conflict();
        jdbc.update("UPDATE contributors SET updated_at=now(), version=version+1 WHERE id=?", id);
    }

    public void revokeSessions(UUID id) {
        jdbc.update("DELETE FROM spring_session WHERE principal_name=?", id.toString());
    }
}
