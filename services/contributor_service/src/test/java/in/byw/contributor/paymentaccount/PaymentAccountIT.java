package in.byw.contributor.paymentaccount;

import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import in.byw.contributor.paymentaccount.application.PaymentAccountService.Review;
import in.byw.contributor.privacy.FieldEncryption;
import in.byw.contributor.privacy.ContactLookup;
import in.byw.contributor.auth.application.PasswordHashing;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import jakarta.servlet.Filter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "CONTRIBUTOR_OPERATOR_ID=reviewer", "OPERATOR_TO_CONTRIBUTOR_KEY=operator_fixture_abcdefghijklmnopqrstuvwxyz123456"})
@ActiveProfiles("sandbox")
@ExtendWith(OutputCaptureExtension.class)
class PaymentAccountIT {
    private static final String SELF = "/api/v1/contributors/me/payment-accounts";
    private static final String LOOKUP = "/internal/v1/contributors/eligibility";
    private static final String KEY = "X-Internal-API-Key";
    private static final String NUMBER = "000123456789";
    private static final String HOLDER = "Private Bank Fixture";
    private static final String BODY = """
            {"accountHolderName":"Private Bank Fixture","accountNumber":"000123456789",
             "confirmAccountNumber":"000123456789","ifscCode":"sbin0001234"}
            """;
    private static final String APPROVE = """
            {"verificationStatus":"VERIFIED","status":"ACTIVE","reason":"Bank account ownership manually verified"}
            """;

    @Value("${local.server.port}") int port;
    @Autowired WebApplicationContext context;
    @Autowired JsonMapper mapper;
    @Autowired FieldEncryption encryption;
    @Autowired PaymentAccountService service;
    @Value("${ORDER_TO_CONTRIBUTOR_KEY}") String orderKey;
    @Value("${OPERATOR_TO_CONTRIBUTOR_KEY}") String operatorKey;
    @Value("${CONTRIBUTOR_DB_URL}") String url;
    private final UUID contributorId = UUID.randomUUID();
    private final String username = "user" + contributorId.toString().substring(0, 8);
    private JdbcTemplate admin;
    private MockMvc mvc;
    private MockHttpSession session;
    private String csrf;

    @BeforeEach
    void setUp() throws Exception {
        assertEquals("disposable-ci", System.getenv("CONTRIBUTOR_TEST_CLUSTER"));
        admin = new JdbcTemplate(new DriverManagerDataSource(url, "contributor_migration",
                System.getenv("CONTRIBUTOR_MIGRATION_PASSWORD")));
        insertContributor(contributorId, username);
        prepareSession();
    }

    private void insertContributor(UUID id, String login) {
        admin.update("""
                INSERT INTO contributors(id, username, full_name, category_id, status,
                    email_encrypted, email_lookup_hash, primary_phone_encrypted, primary_phone_lookup_hash)
                SELECT ?, ?, 'Public Fixture', id, 'ACTIVE', 'x', sha256(uuid_send(gen_random_uuid())),
                    'y', sha256(uuid_send(gen_random_uuid())) FROM contributor_categories LIMIT 1
                """, id, login);
        admin.update("INSERT INTO contributor_credentials(id, contributor_id, password_hash) VALUES(gen_random_uuid(), ?, 'disabled')",
                id);
    }

    @Test
    void onlyCurrentActiveProfilePicturesArePublic() throws Exception {
        var directory = java.nio.file.Files.createDirectories(java.nio.file.Path.of(System.getenv("BYW_CONTRIBUTOR_IMAGE_DIRECTORY")));
        String key = UUID.randomUUID() + ".webp";
        String path = "/images/contributors/" + key;
        var file = directory.resolve(key);
        byte[] picture = Base64.getDecoder().decode("UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA");
        java.nio.file.Files.write(file, picture);
        assertEquals(404, mvc.perform(get(path)).andReturn().getResponse().getStatus());
        admin.update("INSERT INTO contributor_profiles(id, contributor_id, profile_picture_key) VALUES(gen_random_uuid(), ?, ?)",
                contributorId, key);
        var response = mvc.perform(get(path)).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        assertEquals("image/webp", response.getContentType());
        assertArrayEquals(picture, response.getContentAsByteArray());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        try (var connection = admin.getDataSource().getConnection(); var statement = connection.createStatement()) {
            statement.execute("SET app.reason='picture visibility test'");
            statement.executeUpdate("UPDATE contributors SET status='BLOCKED' WHERE id='" + contributorId + "'");
            assertEquals(404, mvc.perform(get(path)).andReturn().getResponse().getStatus());
            statement.executeUpdate("UPDATE contributors SET status='ACTIVE' WHERE id='" + contributorId + "'");
        }
        java.nio.file.Files.delete(file);
        assertEquals(404, mvc.perform(get(path)).andReturn().getResponse().getStatus());
        java.nio.file.Files.createSymbolicLink(file, java.nio.file.Files.write(directory.resolve(UUID.randomUUID().toString()), picture));
        assertEquals(404, mvc.perform(get(path)).andReturn().getResponse().getStatus());
    }

    private void prepareSession() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean("requestIdFilter", Filter.class)).build();
        session = new MockHttpSession();
        session.setAttribute("contributorId", contributorId.toString());
        session.setAttribute("absoluteExpiresAt", Instant.now().plusSeconds(3600));
        csrf = call(get("/api/v1/contributors/csrf").session(session), 200).get("token").asString();
    }

    private JsonNode call(MockHttpServletRequestBuilder request, int expected) throws Exception {
        var response = mvc.perform(request).andReturn().getResponse();
        assertEquals(expected, response.getStatus());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        String body = response.getContentAsString();
        assertFalse(body.contains(NUMBER) || body.contains(HOLDER) || body.contains("encrypted"));
        var envelope = mapper.readTree(body);
        assertEquals(response.getHeader("X-Request-ID"), envelope.get("requestId").asString());
        assertEquals(expected < 400, envelope.get("success").asBoolean());
        return envelope.get("data");
    }

    private MockHttpServletRequestBuilder submit(String body) {
        return post(SELF).session(session).contentType("application/json").header("X-CSRF-TOKEN", csrf).content(body);
    }

    private UUID create() throws Exception {
        var data = call(submit(BODY), 201);
        assertEquals("6789", data.get("accountNumberLastFour").asString());
        assertEquals("SBIN0001234", data.get("ifscCode").asString());
        assertEquals("PENDING", data.get("verificationStatus").asString());
        assertEquals("INACTIVE", data.get("status").asString());
        assertFalse(data.get("paymentEligible").asBoolean());
        UUID id = UUID.fromString(data.get("paymentAccountId").asString());
        assertEquals(4, id.version());
        return id;
    }

    private MockHttpServletRequestBuilder patchAccount(UUID owner, UUID account, String key, String body) {
        return patch("/internal/v1/contributors/" + owner + "/payment-accounts/" + account)
                .header(KEY, key).contentType("application/json").content(body);
    }

    private void review(UUID account, String verification, String status) throws Exception {
        String body = APPROVE.replace("VERIFIED", verification).replace("ACTIVE", status);
        var data = call(patchAccount(contributorId, account, operatorKey, body), 200);
        assertEquals(status, data.get("status").asString());
        assertEquals(verification, data.get("verificationStatus").asString());
    }

    private MockHttpServletRequestBuilder lookup() {
        return get(LOOKUP).param("contributorId", contributorId.toString()).header(KEY, orderKey);
    }

    private void ineligible(String reason) throws Exception {
        var data = call(lookup(), 200);
        assertFalse(data.get("eligible").asBoolean());
        assertTrue(data.get("paymentAccountId").isNull());
        assertEquals(reason, data.get("reason").asString());
    }

    private void eligible(UUID account) throws Exception {
        var data = call(lookup(), 200);
        assertTrue(data.get("eligible").asBoolean());
        assertTrue(data.get("reason").isNull());
        assertEquals(account.toString(), data.get("paymentAccountId").asString());
        assertEquals(6, data.size());
    }

    @Test
    void storesOnlyProtectedFieldsAndMasksAllReads(CapturedOutput output) throws Exception {
        ineligible("BANK_ACCOUNT_NOT_REGISTERED");
        UUID account = create();
        ineligible("BANK_ACCOUNT_NOT_VERIFIED");
        var row = admin.queryForMap("SELECT * FROM contributor_payment_accounts WHERE id = ?", account);
        byte[] number = (byte[]) row.get("account_number_encrypted");
        byte[] holder = (byte[]) row.get("account_holder_name_encrypted");
        assertEquals(NUMBER, encryption.decrypt(account, "accountNumber", number));
        assertEquals(HOLDER, encryption.decrypt(account, "accountHolderName", holder));
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(account, "accountHolderName", number));
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(UUID.randomUUID(), "accountNumber", number));
        assertFalse(new String(number, StandardCharsets.ISO_8859_1).contains(NUMBER));
        assertFalse(admin.queryForObject("SELECT to_jsonb(a)::text FROM contributor_payment_accounts a WHERE id = ?",
                String.class, account).contains(NUMBER));
        review(account, "VERIFIED", "ACTIVE");
        eligible(account);
        UUID correlation = UUID.randomUUID();
        var correlated = mvc.perform(lookup().header("X-Request-ID", correlation.toString())).andReturn().getResponse();
        assertEquals(200, correlated.getStatus());
        assertEquals(correlation.toString(), correlated.getHeader("X-Request-ID"));
        var usernameData = call(get(LOOKUP).param("username", username).header(KEY, orderKey), 200);
        assertEquals(account.toString(), usernameData.get("paymentAccountId").asString());
        var history = call(get(SELF).session(session), 200);
        assertTrue(history.get("paymentEligible").asBoolean());
        var first = history.get("paymentAccounts").get(0);
        assertEquals("6789", first.get("accountNumberLastFour").asString());
        assertFalse(first.get("verifiedAt").isNull());
        assertFalse(first.get("activatedAt").isNull());
        assertFalse(output.getAll().contains("Bank account ownership manually verified"));
        String reason = admin.queryForObject("""
                SELECT reason FROM audit_logs WHERE entity_id=? AND actor_type='OPERATOR'
                """, String.class, account);
        String[] parts = reason.split(":");
        assertEquals(account.toString(), parts[1]);
        assertEquals("Bank account ownership manually verified",
                encryption.decrypt(account, "operatorReason", Base64.getDecoder().decode(parts[2])));
        String audit = admin.queryForObject("""
                SELECT to_jsonb(a)::text FROM audit_logs a WHERE entity_id = ? AND actor_type='OPERATOR'
                    AND actor_id='reviewer' AND reason IS NOT NULL
                """, String.class, account);
        for (String sensitive : new String[]{NUMBER, HOLDER, "SBIN0001234", "account_number_last_four", "account_number_encrypted"}) {
            assertFalse(audit.contains(sensitive));
        }
        String logs = output.getAll();
        for (String secret : new String[]{NUMBER, HOLDER, operatorKey, orderKey, csrf, Base64.getEncoder().encodeToString(number)}) {
            assertFalse(logs.contains(secret));
        }
    }

    @Test
    void rejectsInvalidInputBeforePersistence() throws Exception {
        for (String invalid : new String[]{"{}", "null", BODY.replace(HOLDER, "  "), BODY.replaceFirst(NUMBER, "111111111111"),
                BODY.replace(NUMBER, "01234"), BODY.replace(NUMBER, "0001234567890123456789"),
                BODY.replace(NUMBER, "00012345678a"), BODY.replace("sbin0001234", "SBIN1001234"),
                BODY.replace("}", ",\"contributorId\":\"" + contributorId + "\"}"),
                BODY.replace("}", ",\"accountNumber\":\"123456789\"}"),
                BODY.replace("\"000123456789\"", "123456789")}) {
            call(submit(invalid), 400);
        }
        assertEquals(0, call(get(SELF).session(session), 200).get("paymentAccounts").size());
    }

    @Test
    void enforcesSessionCsrfOwnershipAndScopedCredentials() throws Exception {
        call(post(SELF).contentType("application/json").content(BODY), 401);
        call(get(SELF), 401);
        call(post(SELF).session(session).contentType("application/json").content(BODY), 403);
        call(get(SELF).session(session).queryParam("contributorId", UUID.randomUUID().toString()), 400);
        call(get(LOOKUP).param("username", username).header(KEY, "z".repeat(43)), 401);
        call(get(LOOKUP).param("username", username).header(KEY, operatorKey), 403);
        UUID account = create();
        UUID otherId = UUID.randomUUID();
        insertContributor(otherId, "other" + otherId.toString().substring(0, 8));
        var otherSession = new MockHttpSession();
        otherSession.setAttribute("contributorId", otherId.toString());
        otherSession.setAttribute("absoluteExpiresAt", Instant.now().plusSeconds(180));
        assertEquals(0, call(get(SELF).session(otherSession), 200).get("paymentAccounts").size());
        call(patchAccount(otherId, account, operatorKey, APPROVE), 404);
        call(patchAccount(contributorId, account, orderKey, APPROVE), 403);
        call(patchAccount(UUID.randomUUID(), account, operatorKey, APPROVE), 404);
        call(patchAccount(contributorId, account, operatorKey, APPROVE.replace("Bank account ownership manually verified", "")), 400);
        call(patchAccount(contributorId, account, operatorKey, APPROVE.replace("}", ",\"accountNumber\":\"000123456789\"}")), 400);
        ineligible("BANK_ACCOUNT_NOT_VERIFIED");
    }

    @Test
    void rejectsInvalidTransitionsAndRequiresSeparateUnblock() throws Exception {
        UUID account = create();
        call(patchAccount(contributorId, account, operatorKey, APPROVE.replace("VERIFIED", "PENDING")), 409);
        review(account, "VERIFIED", "INACTIVE");
        ineligible("BANK_ACCOUNT_INACTIVE");
        review(account, "VERIFIED", "ACTIVE");
        review(account, "VERIFIED", "BLOCKED");
        ineligible("BANK_ACCOUNT_BLOCKED");
        call(patchAccount(contributorId, account, operatorKey, APPROVE), 409);
        review(account, "VERIFIED", "INACTIVE");
        review(account, "VERIFIED", "ACTIVE");
        eligible(account);
        review(account, "VERIFIED", "INACTIVE");
        ineligible("BANK_ACCOUNT_INACTIVE");
        UUID rejected = create();
        review(rejected, "REJECTED", "INACTIVE");
        ineligible("BANK_ACCOUNT_NOT_VERIFIED");
        call(patchAccount(contributorId, rejected, operatorKey, APPROVE), 409);
    }

    @Test
    void contributorStatusOverridesApprovedAccount() throws Exception {
        UUID account = create();
        review(account, "VERIFIED", "ACTIVE");
        admin.update("UPDATE contributors SET status='INACTIVE' WHERE id=?", contributorId);
        ineligible("CONTRIBUTOR_INACTIVE");
        assertFalse(call(get(SELF).session(session), 200).get("paymentEligible").asBoolean());
        try (var connection = admin.getDataSource().getConnection(); var statement = connection.createStatement()) {
            statement.execute("SET app.reason='test status'");
            statement.executeUpdate("UPDATE contributors SET status='BLOCKED' WHERE id='" + contributorId + "'");
            ineligible("CONTRIBUTOR_BLOCKED");
            call(submit(BODY), 401);
            statement.executeUpdate("UPDATE contributors SET deleted_at=now() WHERE id='" + contributorId + "'");
            call(lookup(), 404);
        }
    }

    @Test
    void replacementPreservesHistoryAndRollsBackOnFailedActivation() throws Exception {
        UUID previous = create();
        review(previous, "VERIFIED", "ACTIVE");
        UUID replacement = create();
        eligible(previous);
        // Force the second write to fail after the previous account has been deactivated.
        String constraint = "fail_" + replacement.toString().replace("-", "");
        admin.execute("ALTER TABLE contributor_payment_accounts ADD CONSTRAINT " + constraint
                + " CHECK (id <> '" + replacement + "' OR status <> 'ACTIVE')");
        try {
            call(patchAccount(contributorId, replacement, operatorKey, APPROVE), 503);
            eligible(previous);
            assertEquals(0, admin.queryForObject("SELECT count(*) FROM audit_logs WHERE entity_id=? AND action='UPDATE'",
                    Integer.class, replacement));
        } finally {
            admin.execute("ALTER TABLE contributor_payment_accounts DROP CONSTRAINT " + constraint);
        }
        review(replacement, "VERIFIED", "ACTIVE");
        eligible(replacement);
        var history = call(get(SELF).session(session), 200).get("paymentAccounts");
        assertEquals(2, history.size());
        assertEquals(previous.toString(), history.get(1).get("paymentAccountId").asString());
        assertEquals("INACTIVE", history.get(1).get("status").asString());
        assertFalse(history.get(1).get("deactivatedAt").isNull());
    }

    @Test
    void concurrentActivationSerializesOnContributor() throws Exception {
        UUID first = create();
        UUID second = create();
        var barrier = new CyclicBarrier(2);
        var approval = new Review("VERIFIED", "ACTIVE", "Manual ownership check");
        try (var executor = Executors.newFixedThreadPool(2)) {
            var left = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.review("reviewer", contributorId, first, approval);
            });
            var right = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return service.review("reviewer", contributorId, second, approval);
            });
            left.get(10, TimeUnit.SECONDS);
            right.get(10, TimeUnit.SECONDS);
        }
        assertEquals(1, admin.queryForObject("""
                SELECT count(*) FROM contributor_payment_accounts WHERE contributor_id=? AND status='ACTIVE'
                """, Integer.class, contributorId));
        assertEquals(2, call(get(SELF).session(session), 200).get("paymentAccounts").size());
    }

    @Test
    void databaseTimeoutIsServiceUnavailableNotAnEligibilityDecision() throws Exception {
        try (var connection = admin.getDataSource().getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.createStatement()) {
                lock.execute("LOCK TABLE contributor_payment_accounts IN ACCESS EXCLUSIVE MODE");
                assertTrue(call(lookup(), 503).isNull());
            } finally {
                connection.rollback();
            }
        }
    }

    @Test
    void databaseProtectsHistoryAndIgnoresSoftDeletedAccounts() throws Exception {
        UUID account = create();
        assertThrows(DataAccessException.class, () -> admin.update(
                "UPDATE contributor_payment_accounts SET ifsc_code='ABCD0001234' WHERE id=?", account));
        assertThrows(DataAccessException.class, () -> admin.update(
                "DELETE FROM contributor_payment_accounts WHERE id=?", account));
        try (var connection = admin.getDataSource().getConnection();
             var reason = connection.createStatement();
             var archive = connection.prepareStatement("UPDATE contributor_payment_accounts SET deleted_at=now() WHERE id=?")) {
            reason.execute("SET app.reason='archive test fixture'");
            archive.setObject(1, account);
            assertEquals(1, archive.executeUpdate());
        }
        ineligible("BANK_ACCOUNT_NOT_REGISTERED");
        assertEquals(0, call(get(SELF).session(session), 200).get("paymentAccounts").size());
        call(patchAccount(contributorId, account, operatorKey, APPROVE), 404);
    }

    @Test
    void realLoginRotatesSessionAndCsrfBeforeBankSubmission(@Autowired ContactLookup contacts,
            @Autowired PasswordHashing passwords) throws Exception {
        String email = username + "@example.test";
        String password = "Test-only-password!";
        try (var connection = admin.getDataSource().getConnection(); var statement = connection.createStatement()) {
            statement.execute("SET app.reason='login fixture'");
            try (var identity = connection.prepareStatement("UPDATE contributors SET email_lookup_hash=? WHERE id=?");
                 var credential = connection.prepareStatement("UPDATE contributor_credentials SET password_hash=? WHERE contributor_id=?")) {
                identity.setBytes(1, contacts.email(email));
                identity.setObject(2, contributorId);
                identity.executeUpdate();
                credential.setString(1, passwords.encode(password));
                credential.setObject(2, contributorId);
                credential.executeUpdate();
            }
        }
        HttpClient client = HttpClient.newHttpClient();
        URI origin = URI.create("http://127.0.0.1:" + port);
        URI tokenUrl = origin.resolve("/api/v1/contributors/csrf");
        var initial = client.send(HttpRequest.newBuilder(tokenUrl).GET().build(), HttpResponse.BodyHandlers.ofString());
        String token = mapper.readTree(initial.body()).get("data").get("token").asString();
        String cookie = initial.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        String login = mapper.writeValueAsString(java.util.Map.of("email", email, "password", password));
        var authenticated = client.send(HttpRequest.newBuilder(origin.resolve("/api/v1/contributors/login"))
                .header("Cookie", cookie).header("X-CSRF-TOKEN", token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(login)).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, authenticated.statusCode());
        String rotated = authenticated.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        assertFalse(cookie.equals(rotated));
        var refreshed = client.send(HttpRequest.newBuilder(tokenUrl).header("Cookie", rotated).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String fresh = mapper.readTree(refreshed.body()).get("data").get("token").asString();
        var submit = HttpRequest.newBuilder(origin.resolve(SELF)).header("Cookie", rotated)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(BODY));
        assertEquals(403, client.send(submit.setHeader("X-CSRF-TOKEN", token).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
        var result = client.send(submit.setHeader("X-CSRF-TOKEN", fresh).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(201, result.statusCode());
        assertFalse(result.body().contains(NUMBER) || result.body().contains(HOLDER));
        assertEquals("PAYMENT_ACCOUNT_CREATED", mapper.readTree(result.body()).get("code").asString());
    }
}
