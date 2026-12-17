package in.byw.order.privacy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class FieldMac {
    private static final Logger logger = LoggerFactory.getLogger(FieldMac.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "signCursor")
                .addKeyValue("step", step).log("order_step");
    }

    private final SecretKeySpec key;

    public FieldMac(byte[] secret) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("HMAC requires at least 256 bits");
        }
        key = new SecretKeySpec(secret, "HmacSHA256");
    }

    public byte[] sign(String value) {
        try {
            step("initialize");
            Mac mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            step("sign");
            return mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC unavailable");
        }
    }
}
