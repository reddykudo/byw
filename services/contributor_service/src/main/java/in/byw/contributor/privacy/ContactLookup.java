package in.byw.contributor.privacy;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class ContactLookup {
    private static final Logger logger = LoggerFactory.getLogger(ContactLookup.class);

    private final FieldMac emailMac;
    private final FieldMac phoneMac;

    public ContactLookup(FieldMac emailMac, FieldMac phoneMac) {
        this.emailMac = emailMac;
        this.phoneMac = phoneMac;
    }

    public byte[] email(String email) {
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "email")
                .addKeyValue("step", "normalizing_email").log("contributor_step");
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || normalized.getBytes(StandardCharsets.UTF_8).length > 254) {
            throw new IllegalArgumentException("Invalid email");
        }
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "email")
                .addKeyValue("step", "computing_lookup").log("contributor_step");
        return emailMac.sign(normalized);
    }

    public byte[] phone(String phone) {
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "phone")
                .addKeyValue("step", "validating_phone").log("contributor_step");
        if (!phone.matches("[+]91[6-9][0-9]{9}")) {
            throw new IllegalArgumentException("Invalid phone");
        }
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "phone")
                .addKeyValue("step", "computing_lookup").log("contributor_step");
        return phoneMac.sign(phone);
    }
}
