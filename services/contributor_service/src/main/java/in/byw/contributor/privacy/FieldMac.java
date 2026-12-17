package in.byw.contributor.privacy;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FieldMac {
    private static final Logger logger = LoggerFactory.getLogger(FieldMac.class);
    private final SecretKeySpec key;

    public FieldMac(byte[] secret) {
        if (secret.length < 32) {
            throw new IllegalArgumentException("HMAC requires at least 256 bits");
        }
        key = new SecretKeySpec(secret, "HmacSHA256");
    }

    public byte[] sign(String value) {
        try {
            logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "sign")
                    .addKeyValue("step", "started").log("contact_lookup_mac_started");
            Mac mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            byte[] digest = mac.doFinal(value.getBytes(StandardCharsets.UTF_8));
            logger.atInfo().addKeyValue("layer", "privacy").addKeyValue("operation", "sign")
                    .addKeyValue("step", "completed").log("contact_lookup_mac_completed");
            return digest;
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC unavailable");
        }
    }
}
