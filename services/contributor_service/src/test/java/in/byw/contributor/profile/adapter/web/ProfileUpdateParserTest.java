package in.byw.contributor.profile.adapter.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class ProfileUpdateParserTest {
    @Test
    void biographyAloneLeavesOtherFieldsUntouched() {
        var changes = ProfileUpdateParser.parse("""
                {"biography":"Teaching physics"}
                """, null);
        assertTrue(changes.biographySupplied());
        assertEquals("Teaching physics", changes.biography());
        assertFalse(changes.secondaryPhoneSupplied());
        assertNull(changes.secondaryPhone());
        assertNull(changes.socialLinks());
        assertEquals(1, changes.changedFieldCount());
    }

    @Test
    void explicitNullClearsFields() {
        var changes = ProfileUpdateParser.parse("""
                {"biography":null,"secondaryPhone":null}
                """, null);
        assertTrue(changes.biographySupplied());
        assertTrue(changes.secondaryPhoneSupplied());
        assertNull(changes.biography());
        assertNull(changes.secondaryPhone());
    }

    @Test
    void phoneAndPictureCanOmitBiography() throws Exception {
        var picture = new MockMultipartFile("picture", new byte[]{1, 2});
        var changes = ProfileUpdateParser.parse("""
                {"secondaryPhone":"+919123456789"}
                """, picture);
        assertFalse(changes.biographySupplied());
        assertEquals("+919123456789", changes.secondaryPhone());
        assertArrayEquals(picture.getBytes(), changes.picture());
    }

    @Test
    void socialLinkCanHaveNullLabel() {
        var changes = ProfileUpdateParser.parse("""
                {"socialLinks":[{"platform":"WEBSITE","url":"https://example.org","displayName":null}]}
                """, null);
        assertNull(changes.socialLinks().getFirst().displayName());
        assertEquals(1, changes.changedFieldCount());
    }

    @Test
    void rejectsNonTextBiography() {
        var error = assertThrows(ResponseStatusException.class, () -> ProfileUpdateParser.parse("""
                {"biography":12}
                """, null));
        assertEquals(400, error.getStatusCode().value());
    }
}
