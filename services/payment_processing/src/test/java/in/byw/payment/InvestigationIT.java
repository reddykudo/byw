package in.byw.payment;

import java.net.URI;
import java.net.http.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties="management.server.port=0")
@ActiveProfiles("sandbox")
class InvestigationIT {
    @LocalServerPort int port;
    private final String key = System.getenv("INVESTIGATION_TO_PAYMENT_KEY");
    private static final String ID = "10000000-0000-4000-8000-000000000001";
    private final HttpClient client = HttpClient.newHttpClient();

    private JsonNode get(String path, String credential, int status) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/internal/v1/operator/" + path))
                .header("X-Internal-API-Key",credential).build();
        var response = client.send(request,HttpResponse.BodyHandlers.ofString());
        assertEquals(status,response.statusCode());
        assertEquals("no-store",response.headers().firstValue("Cache-Control").orElseThrow());
        assertFalse(response.body().contains("paymentAccountId"));
        assertFalse(response.body().contains("PRIVATE_FIXTURE"));
        var body = JsonMapper.builder().build().readTree(response.body());
        assertEquals(response.headers().firstValue("X-Request-ID").orElseThrow(),body.get("requestId").asString());
        assertEquals(status == 200,body.get("success").asBoolean());
        return body.get("data");
    }

    @Test
    void scopedInvestigation() throws Exception {
        String path = "payment-investigations/";
        get(path+ID,"invalid",401);
        get(path+ID,System.getenv("ORDER_TO_PAYMENT_KEY"),403);
        get(path+ID+"?raw=true",key,400);
        get(path+UUID.randomUUID(),key,404);
        var report = get(path+ID,key,200);
        assertTrue(report.get("timingHold").asBoolean());
        assertEquals(2,report.get("events").size());
        assertEquals(0,report.get("acceptedCaptures").asInt());
        assertEquals(10242,report.get("amountInPaise").asInt());
    }
}
