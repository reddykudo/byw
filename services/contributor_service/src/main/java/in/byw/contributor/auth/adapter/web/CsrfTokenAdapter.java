package in.byw.contributor.auth.adapter.web;

import jakarta.servlet.http.HttpSession;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox")
public class CsrfTokenAdapter {
    private static final Logger logger = LoggerFactory.getLogger(CsrfTokenAdapter.class);

    static final String SESSION_ATTRIBUTE = "csrfToken";
    static final String HEADER_NAME = "X-CSRF-TOKEN";
    private static final int TOKEN_BYTES = 32;
    private final SecureRandom random = new SecureRandom();

    public CsrfTokenAdapter() {}

    String getOrCreateMaskedToken(HttpSession session) {
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "getOrCreateMaskedToken")
                .addKeyValue("step", "reading_session_token").log("contributor_step");
        String token = (String) session.getAttribute(SESSION_ATTRIBUTE);
        if (token == null) token = rotate(session);
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "getOrCreateMaskedToken")
                .addKeyValue("step", "masking_token").log("contributor_step");
        return mask(token);
    }

    String rotate(HttpSession session) {
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "rotate")
                .addKeyValue("step", "generating_token").log("contributor_step");
        byte[] token = new byte[TOKEN_BYTES];
        random.nextBytes(token);
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "rotate")
                .addKeyValue("step", "storing_token").log("contributor_step");
        session.setAttribute(SESSION_ATTRIBUTE, encoded);
        return encoded;
    }

    boolean matches(String token, String maskedToken) {
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "matches")
                .addKeyValue("step", "checking_token_presence").log("contributor_step");
        if (token == null || maskedToken == null) return false;
        try {
            logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "matches")
                    .addKeyValue("step", "decoding_token").log("contributor_step");
            byte[] encodedMask = Base64.getUrlDecoder().decode(maskedToken);
            byte[] expected = Base64.getUrlDecoder().decode(token);
            if (expected.length != TOKEN_BYTES || encodedMask.length != expected.length * 2) return false;
            logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "matches")
                    .addKeyValue("step", "removing_mask").log("contributor_step");
            byte[] unmasked = new byte[expected.length];
            for (int index = 0; index < expected.length; index++) {
                unmasked[index] = (byte) (encodedMask[index] ^ encodedMask[index + expected.length]);
            }
            logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "matches")
                    .addKeyValue("step", "comparing_tokens").log("contributor_step");
            return MessageDigest.isEqual(expected, unmasked);
        } catch (IllegalArgumentException invalidToken) {
            return false;
        }
    }

    private String mask(String token) {
        byte[] expected = Base64.getUrlDecoder().decode(token);
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "mask")
                .addKeyValue("step", "generating_mask").log("contributor_step");
        byte[] mask = new byte[expected.length];
        random.nextBytes(mask);
        byte[] output = new byte[mask.length + expected.length];
        for (int index = 0; index < expected.length; index++) {
            output[index] = mask[index];
            output[index + expected.length] = (byte) (mask[index] ^ expected[index]);
        }
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "mask")
                .addKeyValue("step", "encoding_mask").log("contributor_step");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(output);
    }
}
