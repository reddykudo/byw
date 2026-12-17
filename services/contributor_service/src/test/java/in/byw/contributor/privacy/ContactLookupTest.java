package in.byw.contributor.privacy;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ContactLookupTest {
    @Test
    void normalizesEmailChecksUtf8LengthAndRequiresCanonicalIndianPhone() {
        byte[] phoneKey = new byte[32];
        phoneKey[0] = 2;
        var lookup = new ContactLookup(new FieldMac(new byte[32]), new FieldMac(phoneKey));
        assertArrayEquals(lookup.email("test@example.com"), lookup.email(" TEST@EXAMPLE.COM "));
        assertThrows(IllegalArgumentException.class, () -> lookup.email("é".repeat(128)));
        assertThrows(IllegalArgumentException.class, () -> lookup.phone("9876543210"));
        assertEquals(32, lookup.phone("+919876543210").length);
    }
}
