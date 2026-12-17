package in.byw.order.privacy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public final class FieldEncryption {
    private static final Logger logger = LoggerFactory.getLogger(FieldEncryption.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "protectDetails")
                .addKeyValue("step", step).log("order_step");
    }

    private static final byte FORMAT = 1;
    private static final int HEADER_BYTES = 5;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BYTES = 16;
    private final int currentVersion;
    private final Map<Integer, SecretKeySpec> keys = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

    public FieldEncryption(int currentVersion, Map<Integer, byte[]> keyRing) {
        this.currentVersion = currentVersion;
        keyRing.forEach((version, key) -> {
            if (version < 1 || key.length != 32) {
                throw new IllegalArgumentException("Invalid field encryption key configuration");
            }
            keys.put(version, new SecretKeySpec(key, "AES"));
        });
        if (!keys.containsKey(currentVersion)) {
            throw new IllegalArgumentException("Missing current encryption key");
        }
    }

    // Stored as format, big-endian key version, nonce, ciphertext and authentication tag.
    public byte[] encrypt(UUID entityId, String field, String value) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] encrypted = transform(Cipher.ENCRYPT_MODE, currentVersion, entityId, field, nonce,
                value.getBytes(StandardCharsets.UTF_8));
        return ByteBuffer.allocate(HEADER_BYTES + NONCE_BYTES + encrypted.length)
                .put(FORMAT).putInt(currentVersion).put(nonce).put(encrypted).array();
    }

    public String decrypt(UUID entityId, String field, byte[] stored) {
        if (stored.length < HEADER_BYTES + NONCE_BYTES + TAG_BYTES || stored[0] != FORMAT) {
            step("failed");
            throw new IllegalStateException("Invalid encrypted field");
        }
        ByteBuffer buffer = ByteBuffer.wrap(stored);
        buffer.get();
        int version = buffer.getInt();
        byte[] nonce = new byte[NONCE_BYTES];
        buffer.get(nonce);
        byte[] encrypted = new byte[buffer.remaining()];
        buffer.get(encrypted);
        byte[] plaintext = transform(Cipher.DECRYPT_MODE, version, entityId, field, nonce, encrypted);
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    private byte[] transform(int mode, int version, UUID entityId, String field, byte[] nonce, byte[] input) {
        SecretKeySpec key = keys.get(version);
        if (key == null || field.isBlank()) {
            step("failed");
            throw new IllegalStateException("Invalid encrypted field context");
        }
        try {
            step("initializeCipher");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
            step("bindContext");
            cipher.updateAAD(ByteBuffer.allocate(HEADER_BYTES + 16).put(FORMAT).putInt(version)
                    .putLong(entityId.getMostSignificantBits()).putLong(entityId.getLeastSignificantBits()).array());
            cipher.updateAAD(field.getBytes(StandardCharsets.UTF_8));
            step("transform");
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            step("failed");
            throw new IllegalStateException("Field protection failed");
        }
    }
}
