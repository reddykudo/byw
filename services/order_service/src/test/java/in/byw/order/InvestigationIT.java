package in.byw.order;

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
    private final String key = System.getenv("INVESTIGATION_TO_ORDER_KEY");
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
        String path = "transactions";
        get(path,"invalid",401);
        get(path,System.getenv("OPERATOR_TO_ORDER_KEY"),403);
        get(path+"?page=1&page=2",key,400);
        get(path+"?status=PAID",key,400);
        get(path+"?orderId=bad",key,400);
        var page = get(path+"?status=CREATED",key,200);
        assertTrue(page.get("hasNext").asBoolean());
        assertEquals(20,page.get("orders").size());
        assertEquals(1,get(path+"?page=2",key,200).get("orders").size());
        var rows = get(path+"?orderId="+ID,key,200).get("orders");
        assertEquals(1,rows.size());
        assertEquals(10242,rows.get(0).get("totalInPaise").asInt());
        assertTrue(get(path+"?contributorId="+UUID.randomUUID(),key,200).get("orders").isEmpty());
    }
}
