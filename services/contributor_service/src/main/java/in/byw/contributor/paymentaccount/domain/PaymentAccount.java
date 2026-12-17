package in.byw.contributor.paymentaccount.domain;

import java.time.Instant;
import java.util.UUID;

public record PaymentAccount(UUID paymentAccountId, String accountNumberLastFour, String ifscCode,
                             String bankName, String verificationStatus, String status,
                             Instant verifiedAt, Instant activatedAt, Instant deactivatedAt,
                             Instant createdAt, Instant updatedAt) {
    public static boolean activeAndVerified(String status, String verificationStatus) {
        return "ACTIVE".equals(status) && "VERIFIED".equals(verificationStatus);
    }

    public boolean activeAndVerified() {
        return activeAndVerified(status, verificationStatus);
    }

    @Override public String toString() { return "PaymentAccount[masked]"; }
}
