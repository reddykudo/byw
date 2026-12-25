package in.byw.contributor.privacy;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.auth.adapter.crypto.Argon2PasswordHashing;
import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import in.byw.contributor.paymentaccount.application.PaymentAccounts;
import java.sql.*;
import java.time.Clock;
import java.util.UUID;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

// Standalone sandbox tool. No server or public onboarding endpoint is started.
public class SandboxContributor {
    private static final String EMAIL = "dummyuser@example.test";
    private static final String PHONE = "+919000000001";
    private static final String HOLDER = "Dummy Contributor";
    private static final String NUMBER = "000123456789";
    private static final String IFSC = "SBIN0001234";
    private static final String PICTURE = "a52c0332-7609-4eb9-8414-4bc3b35b0476.webp";
    private final PrivacyConfiguration privacy = new PrivacyConfiguration(new StandardEnvironment());
    private final FieldEncryption encryption = privacy.fieldEncryption();
    private final ContactLookup lookup = privacy.contactLookup();
    private final Argon2PasswordHashing hashing = new Argon2PasswordHashing();

    public static void main(String[] args) {
        try {
            if (!"SANDBOX".equals(System.getenv("BYW_SEED_MODE"))) throw new IllegalStateException();
            new SandboxContributor().seed();
        } catch (Exception failure) {
            System.err.println("Sandbox seed stopped. Check migration status, credentials, existing fixtures and password. No accounts were reset.");
            System.exit(1);
        }
    }

    private static void require(boolean condition) {
        if (!condition) throw new IllegalStateException();
    }

    private void seed() throws Exception {
        String url = "jdbc:postgresql://127.0.0.1:15432/contributor_db?connectTimeout=5&socketTimeout=30";
        String password = System.getenv("DUMMY_PASSWORD");
        require(password != null && password.length() >= 14 && password.length() <= 128);
        var runtime = new DriverManagerDataSource(url, "contributor_runtime", System.getenv("CONTRIBUTOR_DB_PASSWORD"));
        try (Connection owner = DriverManager.getConnection(url, "contributor_migration",
                System.getenv("CONTRIBUTOR_MIGRATION_PASSWORD"));
             var context = new AnnotationConfigApplicationContext()) {
            var manager = new DataSourceTransactionManager(runtime);
            context.getEnvironment().setActiveProfiles("sandbox");
            context.registerBean(DriverManagerDataSource.class, () -> runtime);
            context.registerBean(JdbcTemplate.class, () -> new JdbcTemplate(runtime));
            context.registerBean(DataSourceTransactionManager.class, () -> manager);
            context.scan("in.byw.contributor.infrastructure", "in.byw.contributor.paymentaccount.adapter.persistence");
            context.refresh();
            var accounts = new PaymentAccountService(context.getBean(PaymentAccounts.class),
                    context.getBean(ContributorTransactions.class), encryption::encrypt, Clock.systemUTC(),
                    context.getBean(ContributorEvents.class), 9, 18);
            try (var statement = owner.createStatement()) {
                statement.execute("SET lock_timeout='3s'");
                statement.execute("SELECT pg_advisory_lock(4110701)");
            }
            owner.setAutoCommit(false);
            UUID id = onboard(owner, password);
            owner.commit();
            System.out.println("Contributor, login and profile verified.");
            // Lock the contributor before inspecting destinations, including on reruns.
            new TransactionTemplate(manager).executeWithoutResult(transaction -> {
                var jdbc = context.getBean(JdbcTemplate.class);
                require("ACTIVE".equals(jdbc.queryForObject(
                        "SELECT status FROM contributors WHERE id=? AND deleted_at IS NULL FOR UPDATE", String.class, id)));
                var history = accounts.list(id).paymentAccounts();
                UUID bankId;
                if (history.isEmpty()) {
                    require(jdbc.queryForObject("SELECT count(*) FROM contributor_payment_accounts WHERE contributor_id=?",
                            Integer.class, id) == 0);
                    bankId = accounts.submit(id, new PaymentAccountService.Details(HOLDER, NUMBER, NUMBER, IFSC)).paymentAccountId();
                } else {
                    require(history.size() == 1);
                    var existing = history.getFirst();
                    bankId = existing.paymentAccountId();
                    verifyExisting(owner, id, bankId);
                    if (existing.activeAndVerified()) return;
                    require("PENDING".equals(existing.verificationStatus()) && "INACTIVE".equals(existing.status()));
                }
                if ("APPROVE".equals(System.getenv("SANDBOX_REVIEW"))) {
                    accounts.review(System.getenv("SANDBOX_OPERATOR"), id, bankId,
                            new PaymentAccountService.Review("VERIFIED", "ACTIVE", "Explicit sandbox fixture approval"));
                }
            });
            var result = accounts.list(id);
            var account = result.paymentAccounts().getFirst();
            verifyExisting(owner, id, account.paymentAccountId());
            System.out.printf("dummyuser | %s | %s | paymentEligible=%s%n",
                    account.verificationStatus(), account.status(), result.paymentEligible());
        }
    }

    private UUID onboard(Connection connection, String password) throws SQLException {
        try (var query = connection.createStatement()) {
            query.execute("SET LOCAL app.reason='Sandbox contributor onboarding'");
            try (var rows = query.executeQuery("SELECT id,username FROM contributors LIMIT 2")) {
                if (rows.next()) {
                    UUID id = rows.getObject(1, UUID.class);
                    require("dummyuser".equals(rows.getString(2)) && !rows.next());
                    verifyLogin(connection, id, password);
                    return id;
                }
            }
        }
        UUID id = UUID.randomUUID();
        insert(connection, """
                INSERT INTO contributors(id,full_name,username,email_encrypted,email_lookup_hash,
                    primary_phone_encrypted,primary_phone_lookup_hash,category_id,status)
                SELECT ?,?, 'dummyuser', ?, ?, ?, ?, id, 'ACTIVE'
                FROM contributor_categories WHERE code='TECHNOLOGY' AND is_active AND deleted_at IS NULL
                """, id, HOLDER, encryption.encrypt(id,"email",EMAIL), lookup.email(EMAIL),
                encryption.encrypt(id,"primary_phone",PHONE), lookup.phone(PHONE));
        insert(connection, """
                INSERT INTO contributor_profiles(id,contributor_id,profile_picture_key,biography)
                VALUES (gen_random_uuid(),?,?, 'Sandbox profile for manual API testing.')
                """, id, PICTURE);
        insert(connection, """
                INSERT INTO contributor_credentials(id,contributor_id,password_hash,must_change_password)
                VALUES (gen_random_uuid(),?,?,false)
                """, id, hashing.encode(password));
        insert(connection, """
                INSERT INTO contributor_social_links(id,contributor_id,platform,url,display_name)
                VALUES (gen_random_uuid(),?,'WEBSITE','https://example.com/','Website')
                """, id);
        verifyLogin(connection, id, password);
        return id;
    }

    private void verifyLogin(Connection connection, UUID id, String password) throws SQLException {
        try (var query = connection.prepareStatement("""
                SELECT email_encrypted,primary_phone_encrypted,password_hash FROM contributors c
                JOIN contributor_credentials k ON k.contributor_id=c.id AND k.deleted_at IS NULL
                JOIN contributor_profiles p ON p.contributor_id=c.id AND p.deleted_at IS NULL
                WHERE c.id=? AND email_lookup_hash=? AND primary_phone_lookup_hash=?
                  AND c.status='ACTIVE' AND c.deleted_at IS NULL
                """)) {
            query.setObject(1,id);
            query.setBytes(2,lookup.email(EMAIL));
            query.setBytes(3,lookup.phone(PHONE));
            try (var rows = query.executeQuery()) {
                require(rows.next() && EMAIL.equals(encryption.decrypt(id,"email",rows.getBytes(1)))
                        && PHONE.equals(encryption.decrypt(id,"primary_phone",rows.getBytes(2)))
                        && hashing.matches(password,rows.getString(3)));
            }
        }
    }

    private void verifyExisting(Connection connection, UUID id, UUID bankId) {
        try (var query = connection.prepareStatement("""
                SELECT account_holder_name_encrypted,account_number_encrypted,ifsc_code,account_number_last_four
                FROM contributor_payment_accounts WHERE contributor_id=? AND id=? AND deleted_at IS NULL
                """)) {
            query.setObject(1,id);
            query.setObject(2,bankId);
            try (var rows = query.executeQuery()) {
                require(rows.next() && HOLDER.equals(encryption.decrypt(bankId,"accountHolderName",rows.getBytes(1)))
                        && NUMBER.equals(encryption.decrypt(bankId,"accountNumber",rows.getBytes(2)))
                        && IFSC.equals(rows.getString(3)) && NUMBER.endsWith(rows.getString(4)));
            }
        } catch (SQLException failure) {
            throw new IllegalStateException();
        }
    }

    private void insert(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) statement.setObject(i+1, values[i]);
            require(statement.executeUpdate() == 1);
        }
    }
}
