package in.byw.contributor.eligibility.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorEvents.Step;
import in.byw.contributor.eligibility.application.EligibilityLookup.Candidate;
import in.byw.contributor.paymentaccount.domain.PaymentAccount;
import java.util.Optional;
import java.util.UUID;
import static in.byw.contributor.application.ContributorEvents.Policy.PAYMENT_ELIGIBILITY;

public class PaymentEligibilityService {
    private final EligibilityLookup repository;
    private final ContributorEvents events;

    public PaymentEligibilityService(EligibilityLookup repository, ContributorEvents events) {
        this.repository = repository;
        this.events = events;
    }

    public static UUID parseId(String value) {
        if (!value.matches("(?i)[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")) {
            throw new IllegalArgumentException("Invalid contributor identifier");
        }
        return UUID.fromString(value);
    }

    public record Result(UUID contributorId, String username, String fullName, UUID paymentAccountId,
                         boolean eligible, String reason) {
        @Override public String toString() { return "Result[redacted]"; }
    }

    public Optional<Result> find(String username, UUID contributorId) {
        events.progress(PAYMENT_ELIGIBILITY, Step.LOAD_CANDIDATE);
        return repository.find(username, contributorId).map(candidate -> {
            events.progress(PAYMENT_ELIGIBILITY, Step.CHECK_PAYMENT_STATUS);
            String reason = ineligibilityReason(candidate);
            boolean eligible = reason == null;
            return new Result(candidate.contributorId(), candidate.username(), candidate.fullName(),
                    eligible ? candidate.paymentAccountId() : null, eligible, reason);
        });
    }

    public static String ineligibilityReason(Candidate candidate) {
        if ("BLOCKED".equals(candidate.contributorStatus())) return "CONTRIBUTOR_BLOCKED";
        if (!"ACTIVE".equals(candidate.contributorStatus())) return "CONTRIBUTOR_INACTIVE";
        if (candidate.paymentAccountId() == null) return "BANK_ACCOUNT_NOT_REGISTERED";
        if (PaymentAccount.activeAndVerified(candidate.accountStatus(), candidate.verificationStatus())) return null;
        if ("BLOCKED".equals(candidate.accountStatus())) return "BANK_ACCOUNT_BLOCKED";
        if (!"VERIFIED".equals(candidate.verificationStatus())) return "BANK_ACCOUNT_NOT_VERIFIED";
        return "BANK_ACCOUNT_INACTIVE";
    }
}
