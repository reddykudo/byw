package in.byw.contributor.privacy;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FieldEncryptionTest {
    private final UUID entityId = UUID.fromString("550e8400-e29b-41d4-a716-446655440002");
    private final FieldEncryption encryption = new FieldEncryption(1, Map.of(1, new byte[32]));

    @Test
    void decryptsIndependentOpenSslVector() {
        byte[] stored = HexFormat.of().parseHex("0100000001" + "00".repeat(12)
                + "a8ce384938120e78cd619255b0e9a3f94d8ae8aa974470");
        assertEquals("fixture", encryption.decrypt(entityId, "phone", stored));
    }

    @Test
    void rejectsWrongFieldEntityAndEveryModifiedByte() {
        byte[] stored = encryption.encrypt(entityId, "phone", "fixture");
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(entityId, "name", stored));
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(UUID.randomUUID(), "phone", stored));
        for (int index = 0; index < stored.length; index++) {
            byte[] modified = stored.clone();
            modified[index] ^= 1;
            assertThrows(IllegalStateException.class, () -> encryption.decrypt(entityId, "phone", modified));
        }
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(entityId, "phone", new byte[0]));
    }

    @Test
    void usesFreshNoncesAndReadsHistoricalUnicodeAfterRotation() {
        String value = "धन्यवाद 🌻";
        byte[] stored = encryption.encrypt(entityId, "name", value);
        assertFalse(Arrays.equals(stored, encryption.encrypt(entityId, "name", value)));
        byte[] next = new byte[32];
        next[0] = 1;
        var rotated = new FieldEncryption(2, Map.of(1, new byte[32], 2, next));
        assertEquals(value, rotated.decrypt(entityId, "name", stored));
        byte[] latest = rotated.encrypt(entityId, "name", value);
        assertThrows(IllegalStateException.class, () -> encryption.decrypt(entityId, "name", latest));
    }

    @Test
    void validatesKeyLengthsAndMatchesIndependentHmacVector() {
        assertThrows(IllegalArgumentException.class, () -> new FieldEncryption(1, Map.of(1, new byte[16])));
        assertThrows(IllegalArgumentException.class, () -> new FieldEncryption(2, Map.of(1, new byte[32])));
        assertThrows(IllegalArgumentException.class, () -> new FieldMac(new byte[31]));
        var mac = new FieldMac(new byte[32]);
        assertEquals("0215e942634c2cc040dfb470595367e1fab6f84cb60c57cc38e8a3771ac5d2e2",
                HexFormat.of().formatHex(mac.sign("example@example.com")));
    }
}
