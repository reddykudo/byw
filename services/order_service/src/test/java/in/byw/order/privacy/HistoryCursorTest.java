package in.byw.order.privacy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class HistoryCursorTest {
    @Autowired JsonMapper mapper;

    @Test
    void bindsCursorToContributorAndPreservesPostgresPrecision() {
        var cursor = new HistoryCursor(new FieldMac(new byte[32]), mapper);
        UUID owner = UUID.randomUUID();
        var position = new HistoryCursor.Position(Instant.parse("2026-12-12T05:00:00.123456Z"), UUID.randomUUID());
        String encoded = cursor.encode(owner, position);
        assertEquals(position, cursor.decode(owner, encoded));
        assertThrows(IllegalArgumentException.class, () -> cursor.decode(UUID.randomUUID(), encoded));
        for (String invalid : new String[]{"", "x".repeat(2049), encoded + "=", encoded.substring(1),
                encoded.replace(".", ".."), "A" + encoded.substring(1), encoded.substring(0, encoded.length() - 1) + "!"}) {
            var failure = assertThrows(IllegalArgumentException.class, () -> cursor.decode(owner, invalid));
            assertEquals("INVALID_CURSOR", failure.getMessage());
        }
    }
}
