package in.byw.order.whatsapp.adapter.web;

import in.byw.order.api.ApiResponses;
import in.byw.order.whatsapp.adapter.persistence.DeliveryRepository;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.json.JsonMapper;
import static java.nio.charset.StandardCharsets.UTF_8;

@RestController
@Profile("sandbox & razorpay-test & !production & !prod")
@ConditionalOnProperty(name="whatsapp.webhook.enabled", havingValue="true")
@RequestMapping("/api/v1/webhooks/whatsapp")
public class WhatsAppWebhookController {
    private final ApiResponses responses;
    private final JsonMapper mapper;
    private final DeliveryParser delivery;
    private final SecretKeySpec signingKey;
    private final byte[] token;

    public WhatsAppWebhookController(ApiResponses responses, JsonMapper mapper, DataSource database,
                                     MeterRegistry metrics, Environment env) {
        this.responses = responses;
        this.mapper = mapper;
        delivery = new DeliveryParser(new DeliveryRepository(database), metrics,
                required(env, "WHATSAPP_BUSINESS_ACCOUNT_ID", "[0-9]+"),
                required(env, "WHATSAPP_PHONE_NUMBER_ID", "[0-9]+"));
        signingKey = new SecretKeySpec(required(env, "WHATSAPP_APP_SECRET", "[a-fA-F0-9]{32}").getBytes(UTF_8),
                "HmacSHA256");
        token = required(env, "WHATSAPP_WEBHOOK_VERIFY_TOKEN", "[a-f0-9]{64}").getBytes(UTF_8);
    }

    private static String required(Environment env, String name, String pattern) {
        String value = env.getRequiredProperty(name);
        if (!value.matches(pattern)) throw new IllegalArgumentException("Invalid " + name);
        return value;
    }

    @GetMapping
    public ResponseEntity<?> verify(HttpServletRequest request) {
        String supplied = request.getHeader("X-WhatsApp-Verify");
        String challenge = request.getHeader("X-WhatsApp-Challenge");
        if (request.getQueryString() != null
                || challenge == null || !challenge.matches("[0-9]{1,64}") || supplied == null
                || !MessageDigest.isEqual(token, supplied.getBytes(UTF_8))) return error(403, "FORBIDDEN");
        return ResponseEntity.ok().contentType(org.springframework.http.MediaType.TEXT_PLAIN).body(challenge);
    }

    @PostMapping(consumes="application/json")
    public ResponseEntity<?> receive(HttpServletRequest request) throws IOException, GeneralSecurityException {
        byte[] body = request.getInputStream().readNBytes(262145);
        if (body.length > 262144) return error(413, "PAYLOAD_TOO_LARGE");
        String signature = request.getHeader("X-Hub-Signature-256");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(signingKey);
        if (signature == null || !signature.matches("sha256=[0-9a-f]{64}")
                || java.util.Collections.list(request.getHeaders("X-Hub-Signature-256")).size() != 1
                || !MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(signature.substring(7)))) {
            delivery.count("invalidSignature");
            return error(403, "FORBIDDEN");
        }
        try {
            delivery.accept(mapper.readTree(body));
            return ResponseEntity.ok(responses.success("WHATSAPP_WEBHOOK_RECEIVED", "Webhook received.", null));
        } catch (tools.jackson.core.JacksonException | IllegalArgumentException invalid) {
            return error(400, "INVALID_REQUEST");
        } catch (SQLException failure) {
            delivery.count("storageError");
            return error(503, "SERVICE_UNAVAILABLE");
        }
    }

    private ResponseEntity<?> error(int status, String code) {
        return ResponseEntity.status(status).body(responses.failure(code, "Request unavailable.", Map.of()));
    }
}
