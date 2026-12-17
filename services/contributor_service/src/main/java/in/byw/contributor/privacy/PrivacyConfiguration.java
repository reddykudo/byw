package in.byw.contributor.privacy;

import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class PrivacyConfiguration {
    private static final Logger logger = LoggerFactory.getLogger(PrivacyConfiguration.class);
    private final FieldEncryption encryption;
    private final byte[] emailKey;
    private final byte[] phoneKey;

    PrivacyConfiguration(Environment environment) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "PrivacyConfiguration")
                .addKeyValue("step", "started").log("privacy_configuration_check_started");
        Map<Integer, byte[]> keys = new HashMap<>();
        Set<String> distinct = new HashSet<>();
        try {
            int current = Integer.parseInt(environment.getProperty("CONTRIBUTOR_AES_VERSION", ""));
            for (String entry : environment.getProperty("CONTRIBUTOR_AES_KEYS", "").split(",", -1)) {
                String[] parts = entry.split(":", 2);
                if (parts.length != 2 || keys.putIfAbsent(Integer.parseInt(parts[0]), decode(parts[1], distinct)) != null) {
                    throw new IllegalArgumentException();
                }
            }
            encryption = new FieldEncryption(current, keys);
            emailKey = decode(environment.getProperty("CONTRIBUTOR_EMAIL_HMAC_KEY", ""), distinct);
            phoneKey = decode(environment.getProperty("CONTRIBUTOR_PHONE_HMAC_KEY", ""), distinct);
        } catch (IllegalArgumentException failure) {
            logger.atError().addKeyValue("layer", "privacy").addKeyValue("operation", "PrivacyConfiguration")
                    .addKeyValue("step", "rejected").log("privacy_configuration_rejected");
            throw new IllegalStateException("Invalid or missing sandbox privacy keys");
        }
        logger.atInfo().addKeyValue("layer", "privacy").addKeyValue("operation", "PrivacyConfiguration")
                .addKeyValue("step", "ready").log("privacy_configuration_ready");
    }

    private static byte[] decode(String encoded, Set<String> distinct) {
        byte[] bytes = Base64.getUrlDecoder().decode(encoded);
        if (bytes.length != 32 || !distinct.add(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))) {
            throw new IllegalArgumentException();
        }
        return bytes;
    }

    @Bean
    FieldEncryption fieldEncryption() {
        return encryption;
    }

    @Bean
    ContactLookup contactLookup() {
        return new ContactLookup(new FieldMac(emailKey), new FieldMac(phoneKey));
    }
}
