package in.byw.contributor;

import in.byw.contributor.auth.application.PasswordHashing;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.auth.application.ContributorAuthenticationService;
import in.byw.contributor.privacy.FieldEncryption;
import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("sandbox")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "byw.contributor.image-directory=${OPERATOR_TEST_IMAGES}"})
class OperatorManagementIT {
    // The existing native WebP writer is unavailable on Apple Silicon.
    @org.springframework.boot.test.context.TestConfiguration
    @org.springframework.context.annotation.Profile("operator-image-fixture")
    static class ImageFixture {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        in.byw.contributor.profile.application.ProfileImages testImages() {
            return new in.byw.contributor.profile.application.ProfileImages() {
                public String store(byte[] picture) {
                    if (picture.length < 8) throw new in.byw.contributor.application.ContributorFailure.InvalidInput();
                    return UUID.randomUUID() + ".webp";
                }
                public void discard(String key) {}
            };
        }
    }

    @Autowired PaymentAccountService bank;

    private JsonNode pending() throws Exception {
        var response = call("GET", "payment-accounts?username=testoperator", null, System.getenv("OPERATOR_TO_CONTRIBUTOR_KEY"));
        assertEquals(200, response.statusCode());
        assertFalse(response.body().contains("000123456789"));
        assertFalse(response.body().contains("Fixture Holder"));
        return mapper.readTree(response.body()).get("data").get("accounts");
    }

    private void bankReviews(UUID id) throws Exception {
        String credential = System.getenv("OPERATOR_TO_CONTRIBUTOR_KEY");
        assertEquals(403, call("GET", "payment-accounts", null, key).statusCode());
        assertEquals(403, call("GET", "categories", null, credential).statusCode());
        assertEquals(400, call("GET", "payment-accounts?page=1&page=2", null, credential).statusCode());
        var details = new PaymentAccountService.Details("Fixture Holder","000123456789","000123456789","SBIN0001234");
        String path = "contributors/" + id + "/payment-accounts/";
        try (var context = org.slf4j.MDC.putCloseable("requestId", UUID.randomUUID().toString())) {
            bank.submit(id, details);
            bank.submit(id, details);
        }
        var rows = pending();
        assertEquals(2, rows.size());
        var decision = new HashMap<String,String>();
        decision.put("status","ACTIVE");
        decision.put("verificationStatus","VERIFIED");
        decision.put("reason","Manual approval");
        String first = path + rows.get(0).get("account").get("paymentAccountId").asString();
        String second = path + rows.get(1).get("account").get("paymentAccountId").asString();
        assertEquals(400, call("PATCH",first,decision,credential).statusCode());
        decision.put("revision", rows.get(0).get("revision").asString());
        assertEquals(403, call("PATCH",first,decision,key).statusCode());
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> approve = () -> call("PATCH",first,decision,credential).statusCode();
            var left = pool.submit(approve);
            var right = pool.submit(approve);
            assertEquals(Set.of(200,409),Set.of(left.get(),right.get()));
        }
        decision.put("revision",rows.get(1).get("revision").asString());
        assertEquals(409,call("PATCH",second,decision,credential).statusCode());
        var replacement = pending().get(0);
        assertTrue(replacement.get("paymentEligible").asBoolean());
        assertEquals("6789",replacement.get("activeLastFour").asString());
        decision.put("revision",replacement.get("revision").asString());
        assertEquals(200,call("PATCH",second,decision,credential).statusCode());
        assertTrue(pending().isEmpty());
        for (String status : List.of("BLOCKED","INACTIVE","ACTIVE","INACTIVE")) {
            var history = call("GET","payment-accounts?filter=ALL&username=testoperator",null,credential);
            var accounts = mapper.readTree(history.body()).get("data").get("accounts");
            assertEquals(2, accounts.size());
            assertEquals("INACTIVE",accounts.get(0).get("account").get("status").asString());
            decision.put("revision",accounts.get(1).get("revision").asString());
            decision.put("status",status);
            assertEquals(200,call("PATCH",second,decision,credential).statusCode());
        }
        try (var context = org.slf4j.MDC.putCloseable("requestId", UUID.randomUUID().toString())) {
            bank.submit(id, details);
        }
        var last = pending().get(0);
        assertFalse(last.get("paymentEligible").asBoolean());
        String target = path + last.get("account").get("paymentAccountId").asString();
        decision.put("revision",last.get("revision").asString());
        decision.put("verificationStatus","REJECTED");
        decision.put("reason"," ");
        assertEquals(400,call("PATCH",target,decision,credential).statusCode());
        decision.put("reason","Unable to verify ownership");
        assertEquals(200,call("PATCH",target,decision,credential).statusCode());
        var rejected = call("GET","payment-accounts?filter=REJECTED&username=testoperator",null,credential);
        var rowsRejected = mapper.readTree(rejected.body()).get("data").get("accounts");
        assertEquals(1, rowsRejected.size());
        decision.put("revision",rowsRejected.get(0).get("revision").asString());
        decision.put("verificationStatus","VERIFIED");
        assertEquals(409,call("PATCH",target,decision,credential).statusCode());
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;
    @Autowired FieldEncryption encryption;
    @Autowired PasswordHashing passwords;
    @Autowired ContributorAuthenticationService authentication;
    private final JsonMapper mapper = new JsonMapper();
    private final HttpClient client = HttpClient.newHttpClient();
    private final String key = System.getenv("MANAGER_TO_CONTRIBUTOR_KEY");

    private HttpResponse<String> call(String method, String path, Object input, String credential) throws Exception {
        var body = input == null ? HttpRequest.BodyPublishers.noBody() :
                HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(input));
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/v1/operator/" + path))
                .header("X-Internal-API-Key", credential).header("Content-Type","application/json")
                .method(method, body).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        var result = mapper.readTree(response.body());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(response.body().contains("example@example.org"));
        assertFalse(response.body().contains("+919000000011"));
        assertFalse(response.body().contains("Manual approval"));
        assertEquals(Set.of("success","code","message","data","errors","requestId","timestamp"), result.propertyNames());
        assertEquals(response.headers().firstValue("X-Request-ID").orElseThrow(),result.get("requestId").asString());
        assertEquals(response.statusCode() < 300, result.get("success").asBoolean());
        assertEquals(response.statusCode() < 300, result.get("errors").isEmpty());
        assertEquals(response.statusCode() >= 400, result.get("data").isNull());
        return response;
    }

    private JsonNode request(String method, String path, Object body, int status) throws Exception {
        var response = call(method,path,body,key);
        assertEquals(status,response.statusCode());
        return mapper.readTree(response.body()).get("data");
    }

    @Test
    void onboardingAndLifecycle() throws Exception {
        assertEquals(403,call("GET","categories",null,System.getenv("ORDER_TO_CONTRIBUTOR_KEY")).statusCode());
        assertEquals(401,call("GET","categories",null,"invalid").statusCode());
        var categories = request("GET","categories",null,200).get("categories");
        var input = new HashMap<String,Object>();
        input.put("username","testoperator");
        input.put("fullName","Example Contributor");
        input.put("categoryId",categories.get(0).get("categoryId").asString());
        input.put("email","example@example.org");
        input.put("primaryPhone","+919000000011");
        input.put("reason","Manual approval");
        input.put("picture","AAAA");
        request("POST","contributors",input,400);
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM contributors WHERE username='testoperator'",Integer.class));
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(96,96,BufferedImage.TYPE_INT_RGB),"png",bytes);
        input.put("picture",Base64.getEncoder().encodeToString(bytes.toByteArray()));
        input.put("status","ACTIVE");
        request("POST","contributors", input,400);
        input.remove("status");
        var data = request("POST","contributors",input,201);
        UUID id = UUID.fromString(data.get("contributorId").asString());
        var path = "contributors/" + id;
        var password = data.get("initialPassword").asString();
        assertTrue(passwords.matches(password,hash(id)));
        assertEquals(id, authentication.login("Example@example.org",password).contributorId());
        assertThrows(org.springframework.dao.DataAccessException.class, () ->
                jdbc.update("UPDATE contributors SET status='ACTIVE' WHERE id=?", id));
        var encrypted = jdbc.queryForObject("SELECT email_encrypted FROM contributors WHERE id=?",byte[].class,id);
        assertEquals(input.get("email"),encryption.decrypt(id,"email",encrypted));
        var duplicate = new HashMap<>(input);
        duplicate.put("username","anotheruser");
        duplicate.put("primaryPhone","+919000000022");
        request("POST","contributors",duplicate,409);
        duplicate.put("email","another@example.org");
        duplicate.put("primaryPhone",input.get("primaryPhone"));
        request("POST","contributors",duplicate,409);
        duplicate.put("username",input.get("username"));
        duplicate.put("primaryPhone","+919000000022");
        request("POST","contributors",duplicate,409);
        assertEquals(1,request("GET","contributors?username=testop",null,200).get("contributors").size());
        assertEquals("INACTIVE",request("GET",path,null,200).get("status").asString());
        request("PATCH",path, Map.of("version",0,"fullName","Edited","categoryId",input.get("categoryId"),
                "reason","Name correction"),200);
        request("PATCH",path+"/status",Map.of("version",1,"status","ACTIVE","reason"," "),400);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> activate = () -> call("PATCH",path+"/status",
                    Map.of("version",1,"status","ACTIVE","reason","Approve"),key).statusCode();
            var first = pool.submit(activate);
            var second = pool.submit(activate);
            assertEquals(Set.of(200,409),Set.of(first.get(),second.get()));
        }
        bankReviews(id);
        jdbc.update("INSERT INTO spring_session VALUES (?,?,1,1,3600,9999999999999,?)",
                UUID.randomUUID().toString(),UUID.randomUUID().toString(),id.toString());
        request("PATCH",path+"/status",Map.of("version",2,"status","BLOCKED","reason","Review"),200);
        assertThrows(ContributorFailure.Unauthenticated.class, () -> authentication.login("example@example.org",password));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?",Integer.class,id.toString()));
        request("PATCH",path+"/status",Map.of("version",3,"status","ACTIVE","reason","Review"),409);
        request("PATCH",path+"/status",Map.of("version",3,"status","INACTIVE","reason","Review"),200);
        jdbc.update("INSERT INTO spring_session VALUES (?,?,1,1,3600,9999999999999,?)",
                UUID.randomUUID().toString(),UUID.randomUUID().toString(),id.toString());
        var reset = request("POST",path+"/password-reset",Map.of("version",4,"reason","Lost password"),200);
        assertTrue(passwords.matches(reset.get("initialPassword").asString(),hash(id)));
        assertFalse(passwords.matches(password,hash(id)));
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name=?",Integer.class,id.toString()));
        assertEquals(id, authentication.login("example@example.org",reset.get("initialPassword").asString()).contributorId());
        request("POST",path+"/password-reset",Map.of("version",4,"reason","Duplicate"),409);
    }

    private String hash(UUID id) {
        return jdbc.queryForObject("SELECT password_hash FROM contributor_credentials WHERE contributor_id=?",String.class,id);
    }
}
