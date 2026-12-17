package in.byw.contributor.paymentaccount.application;

import in.byw.contributor.paymentaccount.domain.PaymentAccount;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface PaymentAccounts {
    record Submission(UUID paymentAccountId, UUID contributorId, byte[] encryptedHolder, byte[] encryptedNumber,
                      String lastFour, String ifscCode, Instant createdAt) {
        @Override public String toString() { return "Submission[redacted]"; }
    }
    record History(String contributorStatus, List<PaymentAccount> accounts) {}

    String lockContributor(UUID contributorId);
    void insert(Submission submission);
    History history(UUID contributorId);
    PaymentAccount lockAccount(UUID contributorId, UUID paymentAccountId);
    void deactivatePrevious(UUID contributorId, UUID paymentAccountId, Instant now);
    PaymentAccount update(UUID contributorId, UUID paymentAccountId, String verificationStatus, String status, Instant now);
}
