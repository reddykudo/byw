package in.byw.contributor.auth.adapter.crypto;

import in.byw.contributor.auth.application.PasswordHashing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox")
public class Argon2PasswordHashing implements PasswordHashing {
    private static final Logger logger = LoggerFactory.getLogger(Argon2PasswordHashing.class);

    private final Argon2PasswordEncoder encoder = new Argon2PasswordEncoder(16, 32, 1, 65536, 3);

    @Override
    public boolean matches(String password, String hash) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "matches")
                .addKeyValue("step", "verifying_hash").log("contributor_step");
        return encoder.matches(password, hash);
    }

    @Override
    public String encode(String password) {
        logger.atDebug().addKeyValue("layer", "privacy").addKeyValue("operation", "encode")
                .addKeyValue("step", "encoding_password").log("contributor_step");
        return encoder.encode(password);
    }
}
