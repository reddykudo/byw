package in.byw.order.privacy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

public final class HistoryCursor {
    private static final Logger logger = LoggerFactory.getLogger(HistoryCursor.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "historyCursor")
                .addKeyValue("step", step).log("order_step");
    }

    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();
    private final FieldMac signer;
    private final JsonMapper mapper;

    public HistoryCursor(FieldMac signer, JsonMapper mapper) {
        this.signer = signer;
        this.mapper = mapper;
    }

    public record Position(Instant completedAt, UUID orderId) {}
    private record Payload(int version, UUID contributorId, Instant completedAt, UUID orderId, String filterHash) {}

    public String encode(UUID contributorId, Position position) {
        step("encode");
        var payload = new Payload(1, contributorId, position.completedAt(), position.orderId(), "");
        String encoded = ENCODER.encodeToString(mapper.writeValueAsBytes(payload));
        return encoded + "." + ENCODER.encodeToString(signer.sign(encoded));
    }

    public Position decode(UUID contributorId, String cursor) {
        step("validateFormat");
        if (cursor == null || cursor.length() > 2048) {
            throw invalid();
        }
        int separator = cursor.indexOf('.');
        if (separator < 1 || separator != cursor.length() - 44) {
            throw invalid();
        }
        String encoded = cursor.substring(0, separator);
        try {
            step("checkSignature");
            byte[] signature = decodeCanonical(cursor.substring(separator + 1));
            if (!MessageDigest.isEqual(signer.sign(encoded), signature)) {
                throw invalid();
            }
            step("validateScope");
            Payload payload = mapper.readValue(decodeCanonical(encoded), Payload.class);
            if (payload == null || payload.version() != 1 || !contributorId.equals(payload.contributorId())
                    || !"".equals(payload.filterHash()) || payload.completedAt() == null || payload.orderId() == null) {
                throw invalid();
            }
            step("accepted");
            return new Position(payload.completedAt(), payload.orderId());
        } catch (JacksonException | IllegalArgumentException failure) {
            throw invalid();
        }
    }

    private static byte[] decodeCanonical(String encoded) {
        byte[] bytes = DECODER.decode(encoded);
        if (!ENCODER.encodeToString(bytes).equals(encoded)) {
            throw invalid();
        }
        return bytes;
    }

    private static IllegalArgumentException invalid() {
        step("rejected");
        return new IllegalArgumentException("INVALID_CURSOR");
    }
}
