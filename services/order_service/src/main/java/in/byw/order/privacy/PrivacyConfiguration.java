package in.byw.order.privacy;

import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class PrivacyConfiguration {
    private final FieldEncryption encryption;
    private final byte[] cursorKey;

    PrivacyConfiguration(Environment environment) {
        Map<Integer, byte[]> keys = new HashMap<>();
        Set<String> distinct = new HashSet<>();
        try {
            int current = Integer.parseInt(environment.getProperty("ORDER_AES_VERSION", ""));
            for (String entry : environment.getProperty("ORDER_AES_KEYS", "").split(",", -1)) {
                String[] parts = entry.split(":", 2);
                if (parts.length != 2 || keys.putIfAbsent(Integer.parseInt(parts[0]), decode(parts[1], distinct)) != null) {
                    throw new IllegalArgumentException();
                }
            }
            encryption = new FieldEncryption(current, keys);
            cursorKey = decode(environment.getProperty("ORDER_CURSOR_HMAC_KEY", ""), distinct);
        } catch (IllegalArgumentException failure) {
            throw new IllegalStateException("Invalid or missing sandbox privacy keys");
        }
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
    HistoryCursor historyCursor(tools.jackson.databind.json.JsonMapper mapper) {
        return new HistoryCursor(new FieldMac(cursorKey), mapper);
    }
}
