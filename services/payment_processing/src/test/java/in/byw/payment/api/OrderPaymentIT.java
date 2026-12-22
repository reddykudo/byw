package in.byw.payment.api;

import com.sun.net.httpserver.HttpServer;
import in.byw.payment.delivery.OrderDelivery;
import in.byw.payment.provider.PaymentProvider;
import in.byw.payment.provider.PaymentProvider.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Both databases must be freshly migrated and the sandbox catalogue seeded.
@EnabledIfEnvironmentVariable(named="ORDER_PAYMENT_E2E", matches="disposable-ci")
@ActiveProfiles({"sandbox","razorpay-test"})
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
        "management.server.port=0",
        "spring.datasource.url=${PAYMENT_TEST_JDBC_URL}", "spring.datasource.password=${PAYMENT_TEST_PASSWORD}",
        "ORDER_TO_PAYMENT_KEY=order_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "CONTRIBUTOR_TO_PAYMENT_KEY=contributor_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "PAYMENT_TO_ORDER_KEY=delivery_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "GATEWAY_FEE_BPS=200", "GATEWAY_TAX_BPS=1800", "ORDER_BASE_URL=http://127.0.0.1:58282",
        "RAZORPAY_KEY_ID=rzp_test_fixture", "RAZORPAY_KEY_SECRET=checkoutFixture",
        "PAYMENT_WORKER_START_DELAY=1h"
})
class OrderPaymentIT {
    private static final String ORDER = "http://127.0.0.1:58282/api/v1/";
    @LocalServerPort int port;
    @org.springframework.beans.factory.annotation.Value("${local.management.port}") int managementPort;
    @Autowired javax.sql.DataSource database;
    @Autowired JsonMapper mapper;
    @Autowired OrderDelivery delivery;
    @MockitoBean PaymentProvider provider;

    private Process startOrder(int contributorPort) throws Exception {
        Path jar = Path.of("../order_service/target/order-service-0.1.0-SNAPSHOT.jar");
        assertTrue(Files.isRegularFile(jar));
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-jar",jar.toString(),"--spring.profiles.active=sandbox,razorpay-test",
                "--server.address=127.0.0.1","--server.port=58282","--order.recovery.enabled=false",
                "--management.server.port=0");
        var environment = builder.environment();
        environment.clear();
        environment.put("APP_TRUSTED_INGRESS","true");
        environment.put("SERVER_FORWARDHEADERSSTRATEGY","native");
        environment.put("SERVER_TOMCAT_REMOTEIP_INTERNALPROXIES","127.0.0.1/32");
        environment.put("ORDER_DB_URL",System.getenv("ORDER_TEST_JDBC_URL"));
        environment.put("ORDER_DB_PASSWORD",System.getenv("ORDER_TEST_PASSWORD"));
        environment.put("PAYMENT_BASE_URL","http://127.0.0.1:"+port);
        environment.put("CONTRIBUTOR_BASE_URL","http://127.0.0.1:"+contributorPort);
        environment.put("ORDER_TO_CONTRIBUTOR_KEY","a".repeat(43));
        environment.put("ORDER_TO_PAYMENT_KEY","order_fixture_abcdefghijklmnopqrstuvwxyz123456");
        environment.put("PAYMENT_TO_ORDER_KEY","delivery_fixture_abcdefghijklmnopqrstuvwxyz123456");
        environment.put("CONTRIBUTOR_TO_ORDER_KEY","c".repeat(43));
        environment.put("ORDER_AES_VERSION","1");
        environment.put("ORDER_AES_KEYS","1:"+"A".repeat(43));
        environment.put("ORDER_CURSOR_HMAC_KEY","B".repeat(42)+"A");
        return builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
    }

    private JsonNode call(HttpClient client, String url, Object body, int expected) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20));
        if (body != null) {
            request.header("Content-Type","application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
            if (url.equals(ORDER+"orders")) request.header("Idempotency-Key",UUID.randomUUID().toString());
        }
        var response = client.send(request.build(),HttpResponse.BodyHandlers.ofByteArray());
        var envelope = mapper.readTree(response.body());
        assertEquals(expected,response.statusCode(),envelope.path("code").asString());
        return envelope.path("data");
    }

    @Test void checkoutToOrderReceiptOverHttp() throws Exception {
        assertEquals("disposable-ci",System.getenv("ORDER_TEST_CLUSTER"));
        assertEquals("disposable-ci",System.getenv("PAYMENT_TEST_CLUSTER"));
        var fixture = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var contributor = mapper.createObjectNode().put("contributorId",UUID.randomUUID().toString())
                .put("paymentAccountId",UUID.randomUUID().toString()).put("username","creator01")
                .put("fullName","Fixture").put("eligible",true).putNull("reason");
        fixture.createContext("/internal/v1/contributors/eligibility", exchange -> {
            var response = mapper.writeValueAsBytes(Map.of("success",true,"code","CONTRIBUTOR_ELIGIBILITY_FETCHED",
                    "data",contributor,"errors",List.of(),"message","OK","timestamp",Instant.now(),
                    "requestId",exchange.getRequestHeaders().getFirst("X-Request-ID")));
            exchange.getResponseHeaders().add("Content-Type","application/json");
            exchange.sendResponseHeaders(200,response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        fixture.start();
        Process order = null;
        try (var client = HttpClient.newHttpClient()) {
            order = startOrder(fixture.getAddress().getPort());
            for (int count=0; count<150; count++) {
                assertTrue(order.isAlive());
                try (var socket = new Socket("127.0.0.1",58282)) { break; }
                catch (ConnectException starting) { Thread.sleep(100); }
            }
            when(provider.createOrder(any(),any())).thenAnswer(call -> {
                OrderRequest request = call.getArgument(0);
                return new ProviderOrder("order_e2e",request.orderId(),request.amountInPaise(),"INR");
            });
            var item = call(client,ORDER+"appreciation-items",null,200).path("items").get(0);
            var created = call(client,ORDER+"orders",Map.of("username","creator01","appreciationItemId",item.path("id"),
                    "confirmedPricing",Map.of("priceInPaise",item.path("priceInPaise"),"estimatedGatewayFeeInPaise",205,
                            "estimatedGatewayTaxInPaise",37,"totalPayableInPaise",10242,"currency","INR")),201);
            UUID id = UUID.fromString(created.path("orderId").asString());
            String path = ORDER+"orders/"+id;
            assertEquals("order_e2e",call(client,path,null,200).at("/checkout/providerOrderId").asString());
            when(provider.fetchOrder(eq("order_e2e"),any())).thenReturn(new ProviderOrder("order_e2e",id,10242,"INR"));
            when(provider.fetchPayment(eq("pay_e2e"),any())).thenReturn(new PaymentEvidence("pay_e2e","order_e2e",10242,
                    "INR",PaymentStatus.CAPTURED,Instant.now()));
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec("checkoutFixture".getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            String signature = HexFormat.of().formatHex(mac.doFinal("order_e2e|pay_e2e".getBytes(StandardCharsets.UTF_8)));
            call(client,"http://127.0.0.1:"+port+"/api/v1/payments/verify",Map.of("orderId",id,
                    "providerOrderId","order_e2e","providerPaymentId","pay_e2e","providerSignature",signature),200);
            assertTrue(call(client,path,null,200).path("receipt").isNull());
            delivery.deliver();
            try (var connection = database.getConnection();
                 var query = connection.prepareStatement("SELECT transaction_source FROM financial_transactions WHERE order_id = ?")) {
                query.setObject(1, id);
                try (var rows = query.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals("CHECKOUT_VERIFICATION", rows.getString(1));
                }
            }
            String metrics = "/actuator/metrics/payment.operation";
            for (int target : new int[]{port, managementPort}) {
                var probe = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + target + metrics)).build();
                var response = client.send(probe, HttpResponse.BodyHandlers.ofString());
                assertEquals(target == managementPort ? 200 : 404, response.statusCode());
            }
            var result = call(client,path,null,200);
            assertEquals("SUCCESSFUL",result.path("status").asString());
            assertEquals(10242,result.at("/receipt/totalPaidInPaise").longValue());
            verifyClientBudgets(client, path);
        } finally {
            fixture.stop(0);
            if (order != null) { order.destroy(); order.waitFor(); }
        }
    }

    private void verifyClientBudgets(HttpClient client, String path) throws Exception {
        String requestId = UUID.randomUUID().toString();
        var request = HttpRequest.newBuilder(URI.create(path)).header("X-Request-ID", requestId);
        request.setHeader("X-Forwarded-For", "192.0.2.1");
        for (int index = 0; index < 6; index++) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.discarding());
            assertEquals(index < 5 ? 200 : 429, response.statusCode());
            assertEquals(requestId, response.headers().firstValue("X-Request-ID").orElseThrow());
        }
        request.setHeader("X-Forwarded-For", "192.0.2.2");
        assertEquals(200, client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode());
    }
}
