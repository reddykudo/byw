package in.byw.order;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "management.server.port=0", "whatsapp.webhook.enabled=true", "whatsapp.enabled=false",
        "WHATSAPP_BUSINESS_ACCOUNT_ID=123", "WHATSAPP_PHONE_NUMBER_ID=456",
        "WHATSAPP_APP_SECRET=aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "WHATSAPP_WEBHOOK_VERIFY_TOKEN=bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"})
@ActiveProfiles({"sandbox","razorpay-test"})
class WhatsAppWebhookIT {
    @LocalServerPort int port;
    @Autowired DataSource database;
    private final HttpClient client = HttpClient.newHttpClient();

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/webhooks/whatsapp"));
    }

    private void post(String body, String signed, int expected) throws Exception {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("a".repeat(32).getBytes(UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(signed.getBytes(UTF_8)));
        var response = client.send(request().header("X-Hub-Signature-256", "sha256=" + signature)
                .header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(expected, response.statusCode());
        assertTrue(response.body().contains("\"success\":" + (expected == 200)));
        assertFalse(response.body().contains("wamid"));
    }

    @Test
    void verifiesChallengeAndRecordsOnlyAuthenticatedMatchingEvidence() throws Exception {
        assertEquals(403,client.send(request().GET().build(),HttpResponse.BodyHandlers.ofString()).statusCode());
        var verify = request().header("X-WhatsApp-Verify","b".repeat(64))
                .header("X-WhatsApp-Challenge","00042").GET().build();
        assertEquals("00042",client.send(verify,HttpResponse.BodyHandlers.ofString()).body());
        String body = """
                {"object":"whatsapp_business_account","entry":[{"id":"123","changes":[{"field":"messages",
                "value":{"metadata":{"phone_number_id":"456"},"statuses":[
                {"id":"wamid.test","status":"read","timestamp":"1700000002",
                "biz_opaque_callback_data":"20000000-0000-4000-8000-000000000001"},
                {"id":"wamid.test","status":"delivered","timestamp":"1700000001",
                "biz_opaque_callback_data":"20000000-0000-4000-8000-000000000001"},
                {"id":"wamid.other","status":"failed","timestamp":"1700000003"}]}}]}]}
                """;
        post(body+" ",body,403);
        post("{","{",400);
        String foreign = body.replace("456","789").replace("wamid.test","wamid.foreign");
        post(foreign,foreign,200);
        post(body,body,200);
        post(body,body,200);
        try (var connection = database.getConnection(); var statement = connection.createStatement();
             var result = statement.executeQuery("""
                    SELECT string_agg(delivery_status,',' ORDER BY occurred_at), count(*) FILTER (WHERE status='UNKNOWN')
                    FROM whatsapp_delivery_events e JOIN whatsapp_notification_jobs j ON j.id=e.job_id
                    """)) {
            assertTrue(result.next());
            assertEquals("delivered,read,failed",result.getString(1));
            assertEquals(2,result.getInt(2));
            try (var summary = statement.executeQuery("""
                    SELECT delivery_status FROM whatsapp_delivery_summary WHERE provider_message_id='wamid.test'
                    """)) {
                assertTrue(summary.next());
                assertEquals("read",summary.getString(1));
            }
        }
    }
}
