package in.byw.order.whatsapp.adapter.http;

import in.byw.order.whatsapp.application.WhatsAppSender;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

public final class MetaWhatsAppSender implements WhatsAppSender {
    private final HttpClient client;
    private final JsonMapper mapper;
    private final URI endpoint;
    private final String token;
    private final String template;
    private final String language;

    public MetaWhatsAppSender(JsonMapper mapper, String version, String senderId, String token,
                              String template, String language) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build(), mapper,
                endpoint(version, senderId), token, template, language);
    }

    private static URI endpoint(String version, String senderId) {
        if (!version.matches("v[0-9]+[.][0-9]+") || !senderId.matches("[0-9]+")) {
            throw new IllegalArgumentException("Invalid WhatsApp Graph version or sender ID");
        }
        return URI.create("https://graph.facebook.com/" + version + "/" + senderId + "/messages");
    }

    MetaWhatsAppSender(HttpClient client, JsonMapper mapper, URI endpoint, String token,
                       String template, String language) {
        if (token.isBlank() || !token.matches("[!-~]+") || !template.matches("[a-z0-9_]+")
                || !language.matches("[a-z]{2,3}(_[A-Z]{2})?")) {
            throw new IllegalArgumentException("Invalid WhatsApp template or credential configuration");
        }
        this.client = client;
        this.mapper = mapper;
        this.endpoint = endpoint;
        this.token = token;
        this.template = template;
        this.language = language;
    }

    @Override
    public Result send(String phone, long totalPaidInPaise) {
        String amount = BigDecimal.valueOf(totalPaidInPaise, 2).toPlainString();
        var parameter = Map.of("type", "text", "text", amount);
        var body = Map.of("type", "body", "parameters", List.of(parameter));
        var content = Map.of("name", template, "language", Map.of("code", language), "components", List.of(body));
        var payload = Map.of("messaging_product", "whatsapp", "to", phone.substring(1),
                "type", "template", "template", content);
        var request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(payload))).build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            int status = response.statusCode();
            LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("layer", "client")
                    .addKeyValue("operation", "whatsapp").addKeyValue("status", status).log("order_step");
            var json = mapper.readTree(response.body());
            if (status == 200 && !json.has("error") && json.path("messages").isArray()
                    && json.path("messages").size() == 1) {
                var message = json.path("messages").path(0);
                String id = message.path("id").asString("");
                if (id.matches("wamid[.][A-Za-z0-9_+/=.:-]{1,249}")
                        && (!message.has("message_status") || "accepted".equals(message.path("message_status").asString("")))) {
                    return new Result(Outcome.ACCEPTED, id);
                }
            }
            if (json.path("error").path("code").isIntegralNumber() && !json.has("messages")) {
                if (status == 429) return new Result(Outcome.SAFE_RETRY, null);
                if (status == 400 || status == 401 || status == 403 || status == 404) {
                    return new Result(Outcome.REJECTED, null);
                }
            }
        } catch (ConnectException | HttpConnectTimeoutException beforeSend) {
            return new Result(Outcome.SAFE_RETRY, null);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException uncertain) {
            // A lost response may already have a provider message ID. Never replay it automatically.
        }
        return new Result(Outcome.UNKNOWN, null);
    }
}
