package in.byw.order.whatsapp.adapter.http;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static in.byw.order.whatsapp.application.WhatsAppSender.*;
import static org.junit.jupiter.api.Assertions.*;

class MetaWhatsAppSenderTest {
    private final JsonMapper mapper = new JsonMapper();
    private final AtomicInteger calls = new AtomicInteger();
    private volatile JsonNode request;
    private volatile String authorization;

    private Result send(int status, String body) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/messages", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                request = mapper.readTree(exchange.getRequestBody());
                authorization = exchange.getRequestHeaders().getFirst("Authorization");
                byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/messages");
            var sender = new MetaWhatsAppSender(HttpClient.newHttpClient(), mapper, url, "fixture", "thanks", "en_IN");
            return sender.send("+919876543210", 10242, java.util.UUID.fromString("10000000-0000-4000-8000-000000000001"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void postsOnlyApprovedTemplateRecipientAndDecimalTotal() throws Exception {
        var result = send(200, """
                {"messages":[{"id":"wamid.test","message_status":"accepted"}]}
                """);
        assertEquals(new Result(Outcome.ACCEPTED, "wamid.test"), result);
        assertEquals("Bearer fixture", authorization);
        assertEquals(mapper.readTree("""
                {"biz_opaque_callback_data":"10000000-0000-4000-8000-000000000001","messaging_product":"whatsapp","to":"919876543210","type":"template",
                 "template":{"name":"thanks","language":{"code":"en_IN"},
                 "components":[{"type":"body","parameters":[{"type":"text","text":"102.42"}]}]}}
                """), request);
        assertFalse(result.toString().contains("wamid"));
        assertEquals(1, calls.get());
    }

    @Test
    void distinguishesThrottledRejectedAndUncertainResponsesWithoutReplaying() throws Exception {
        String error = "{\"error\":{\"code\":130429}}";
        assertEquals(Outcome.SAFE_RETRY, send(429, error).outcome());
        assertEquals(Outcome.REJECTED, send(403, error).outcome());
        assertEquals(Outcome.UNKNOWN, send(500, error).outcome());
        assertEquals(Outcome.UNKNOWN, send(200, "invalid").outcome());
        assertEquals(Outcome.UNKNOWN, send(200, "{\"messages\":[{}]}").outcome());
        assertEquals(Outcome.UNKNOWN, send(200, """
                {"messages":[{"id":"wamid.test","message_status":"held_for_quality_assessment"}]}
                """).outcome());
        assertEquals(Outcome.UNKNOWN, send(429, "{\"error\":null}").outcome());
        assertEquals(Outcome.UNKNOWN, send(200, """
                {"error":{"code":1},"messages":[{"id":"wamid.test"}]}
                """).outcome());
        assertEquals(8, calls.get());
    }

    @Test
    void diagnosesUncertainResponsesWithoutLoggingProviderDataOrResending() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MetaWhatsAppSender.class);
        var events = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            assertEquals(Outcome.UNKNOWN, send(200, "private-body").outcome());
            assertEquals(Outcome.UNKNOWN, send(200, """
                    {"messages":[{"id":"wamid.private","message_status":"held_for_quality_assessment"}]}
                    """).outcome());
            assertEquals(Outcome.UNKNOWN, send(200, """
                    {"messages":[{"id":"private-id"}]}
                    """).outcome());
            assertEquals(3, calls.get());
            var steps = new java.util.ArrayList<String>();
            for (var event : events.list) {
                if (event.getLevel() != ch.qos.logback.classic.Level.WARN) continue;
                assertNull(event.getThrowableProxy());
                assertEquals("order_step", event.getFormattedMessage());
                for (var field : event.getKeyValuePairs()) {
                    assertFalse(field.toString().contains("private"));
                    if (field.key.equals("step")) steps.add(field.value.toString());
                    if (field.key.equals("status")) assertEquals(200, field.value);
                }
            }
            assertEquals(java.util.List.of("invalidJson", "qualityHold", "invalidMessageId"), steps);
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }
}
