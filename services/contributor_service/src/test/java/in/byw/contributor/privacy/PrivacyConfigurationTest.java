package in.byw.contributor.privacy;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class PrivacyConfigurationTest {
    private String fixture(int value) {
        byte[] bytes = new byte[32];
        bytes[0] = (byte) value;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    @Test
    void requiresIndependentKeysAndRejectsDuplicateVersions() {
        var environment = new MockEnvironment()
                .withProperty("CONTRIBUTOR_AES_VERSION", "2")
                .withProperty("CONTRIBUTOR_AES_KEYS", "1:" + fixture(1) + ",2:" + fixture(2))
                .withProperty("CONTRIBUTOR_EMAIL_HMAC_KEY", fixture(3))
                .withProperty("CONTRIBUTOR_PHONE_HMAC_KEY", fixture(4));
        assertNotNull(new PrivacyConfiguration(environment).fieldEncryption());
        environment.setProperty("CONTRIBUTOR_AES_KEYS", "2:" + fixture(3));
        var failure = assertThrows(IllegalStateException.class, () -> new PrivacyConfiguration(environment));
        assertFalse(failure.getMessage().contains(fixture(3)));
        assertNull(failure.getCause());
        environment.setProperty("CONTRIBUTOR_AES_KEYS", "2:" + fixture(1) + ",2:" + fixture(2));
        assertThrows(IllegalStateException.class, () -> new PrivacyConfiguration(environment));
    }
}
