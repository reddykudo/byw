package in.byw.contributor.history.adapter.http;

import com.sun.net.httpserver.HttpServer;
import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.history.application.InvalidHistory;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class PaymentHistoryClientTest {
    @Test void missingAmountsCannotBecomeZeroEarnings() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var mapper = JsonMapper.builder().build();
        UUID owner = UUID.randomUUID();
        String path = "/internal/v1/contributors/" + owner + "/financial-summary";
        server.createContext(path, exchange -> {
            byte[] body = """
                    {"success":true,"code":"FINANCIAL_SUMMARY_FETCHED","data":{"currency":"INR","transactionCount":0}}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var uri = URI.create("http://127.0.0.1:" + server.getAddress().getPort());
            var client = new PaymentHistoryClient(mapper,uri,"a".repeat(43));
            assertThrows(InvalidHistory.class, () -> client.dashboard(owner,null,null,"fixture",
                    new RequestDeadline(Duration.ofSeconds(5))));
        } finally {
            server.stop(0);
        }
    }
}
