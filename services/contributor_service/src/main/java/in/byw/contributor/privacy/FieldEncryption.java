package in.byw.contributor.privacy;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FieldEncryption {
    private static final Logger logger = LoggerFactory.getLogger(FieldEncryption.class);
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
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "encrypt")
                .addKeyValue("step", "started").log("field_encryption_started");
        byte[] nonce = new byte[NONCE_BYTES];
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "encrypt")
                .addKeyValue("step", "generating_nonce").log("contributor_step");
        random.nextBytes(nonce);
        byte[] encrypted = transform(Cipher.ENCRYPT_MODE, currentVersion, entityId, field, nonce,
                value.getBytes(StandardCharsets.UTF_8));
        logger.atInfo().addKeyValue("layer", "privacy").addKeyValue("operation", "encrypt")
                .addKeyValue("step", "completed").log("field_encryption_completed");
        return ByteBuffer.allocate(HEADER_BYTES + NONCE_BYTES + encrypted.length)
                .put(FORMAT).putInt(currentVersion).put(nonce).put(encrypted).array();
    }

    public String decrypt(UUID entityId, String field, byte[] stored) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "decrypt")
                .addKeyValue("step", "started").log("field_decryption_started");
        if (stored.length < HEADER_BYTES + NONCE_BYTES + TAG_BYTES || stored[0] != FORMAT) {
            throw new IllegalStateException("Invalid encrypted field");
        }
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "decrypt")
                .addKeyValue("step", "reading_encrypted_header").log("contributor_step");
        ByteBuffer buffer = ByteBuffer.wrap(stored);
        buffer.get();
        int version = buffer.getInt();
        byte[] nonce = new byte[NONCE_BYTES];
        buffer.get(nonce);
        byte[] encrypted = new byte[buffer.remaining()];
        buffer.get(encrypted);
        byte[] plaintext = transform(Cipher.DECRYPT_MODE, version, entityId, field, nonce, encrypted);
        logger.atInfo().addKeyValue("layer", "privacy").addKeyValue("operation", "decrypt")
                .addKeyValue("step", "completed").log("field_decryption_completed");
        return new String(plaintext, StandardCharsets.UTF_8);
    }

    private byte[] transform(int mode, int version, UUID entityId, String field, byte[] nonce, byte[] input) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "transform")
                .addKeyValue("step", "resolving_key").log("contributor_step");
        SecretKeySpec key = keys.get(version);
        if (key == null || field.isBlank()) {
            throw new IllegalStateException("Invalid encrypted field context");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BYTES * 8, nonce));
            logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "transform")
                    .addKeyValue("step", "binding_context").log("contributor_step");
            cipher.updateAAD(ByteBuffer.allocate(HEADER_BYTES + 16).put(FORMAT).putInt(version)
                    .putLong(entityId.getMostSignificantBits()).putLong(entityId.getLeastSignificantBits()).array());
            cipher.updateAAD(field.getBytes(StandardCharsets.UTF_8));
            logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "transform")
                    .addKeyValue("step", "transforming_field").log("contributor_step");
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Field protection failed");
        }
    }
}
