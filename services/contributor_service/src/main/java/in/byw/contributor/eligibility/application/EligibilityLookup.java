package in.byw.contributor.eligibility.application;

import java.util.Optional;
import java.util.UUID;

public interface EligibilityLookup {
    record Candidate(UUID contributorId, String username, String fullName, String contributorStatus,
                     UUID paymentAccountId, String verificationStatus, String accountStatus) {
        @Override public String toString() { return "Candidate[redacted]"; }
    }

    Optional<Candidate> find(String username, UUID contributorId);
}
