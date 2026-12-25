package in.byw.order;

import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties="management.server.port=0")
@ActiveProfiles("sandbox")
class PricingIT {
    @LocalServerPort int port;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final HttpClient client = HttpClient.newHttpClient();
    private final String key = System.getenv("OPERATOR_TO_ORDER_KEY");
    private static final String BASE = "/internal/v1/operator/";

    private HttpResponse<String> call(String path, Object data, String credential) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Internal-API-Key",credential).header("Content-Type","application/json");
        if (data != null) request.method(path.contains("items/") ? "PATCH" : "POST",
                HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(data)));
        var response = client.send(request.build(),HttpResponse.BodyHandlers.ofString());
        var body = mapper.readTree(response.body());
        assertEquals(response.headers().firstValue("X-Request-ID").orElseThrow(),body.get("requestId").asString());
        assertEquals(response.statusCode()<300,body.get("success").asBoolean());
        assertFalse(response.body().contains("Review"));
        return response;
    }

    private JsonNode request(String path, Object body, int status) throws Exception {
        var response = call(BASE + path,body,key);
        assertEquals(status,response.statusCode(),path);
        return mapper.readTree(response.body()).get("data");
    }

    @Test
    void managesGlobalPricing() throws Exception {
        assertEquals(403,call(BASE+"pricing",null,System.getenv("PAYMENT_TO_ORDER_KEY")).statusCode());
        assertEquals(401,call(BASE+"pricing",null,"invalid").statusCode());
        var item = new HashMap<String,Object>(Map.of("name","Tea","icon","🍵","priceInPaise",101,"active",true,"reason","Review"));
        request("items",item,400);
        item.put("priceInPaise",10000);
        String id = request("items",item,201).get("id").asString();
        request("items",item,409);
        assertTrue(call("/api/v1/appreciation-items",null,key).body().contains("Tea"));
        item.put("version",0);
        item.put("active",false);
        request("items/"+id,item,200);
        request("items/"+id,item,409);
        assertFalse(call("/api/v1/appreciation-items",null,key).body().contains("Tea"));
        request("commissions",Map.of("commissionRateBps",2001,"reason","Review"),400);
        request("commissions",Map.of("commissionRateBps",1000,"reason"," "),400);
        String previous = request("commissions",Map.of("commissionRateBps",1000,"reason","Review"),201).get("id").asString();
        var update = Map.of("commissionRateBps",0,"expectedId",previous,"reason","Review");
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> change = () -> call(BASE+"commissions",update,key).statusCode();
            var left = pool.submit(change);
            var right = pool.submit(change);
            assertEquals(Set.of(201,409),Set.of(left.get(),right.get()));
        }
        var rates = request("pricing",null,200).get("commissions");
        assertEquals(2,rates.size());
        assertEquals(0,rates.get(0).get("commissionRateBps").asInt());
        assertEquals(rates.get(0).get("effectiveFrom"),rates.get(1).get("effectiveUntil"));
    }
}
