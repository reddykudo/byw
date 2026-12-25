package in.byw.contributor.paymentaccount.application;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.paymentaccount.domain.PaymentAccount;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import static in.byw.contributor.application.ContributorEvents.Policy.*;
import static in.byw.contributor.application.ContributorEvents.Step.*;

public class PaymentAccountService {
    public interface Encryptor {
        byte[] encrypt(UUID paymentAccountId, String purpose, String value);
    }

    public record Details(String accountHolderName, String accountNumber, String confirmAccountNumber, String ifscCode) {
        @Override public String toString() { return "Details[redacted]"; }
    }
    public record Review(String verificationStatus, String status, String reason) {
        @Override public String toString() { return "Review[redacted]"; }
    }
    public record Created(UUID paymentAccountId, String accountNumberLastFour, String ifscCode,
                          String verificationStatus, String status, boolean paymentEligible) {
        @Override public String toString() { return "Created[masked]"; }
    }
    public record Accounts(List<PaymentAccount> paymentAccounts, boolean paymentEligible) {}

    private final PaymentAccounts accounts;
    private final ContributorTransactions transactions;
    private final Encryptor encryptor;
    private final Clock clock;
    private final ContributorEvents events;
    private final int minDigits;
    private final int maxDigits;

    public PaymentAccountService(PaymentAccounts accounts, ContributorTransactions transactions, Encryptor encryptor,
                                 Clock clock, ContributorEvents events, int minDigits, int maxDigits) {
        if (minDigits <= 4 || maxDigits < minDigits || maxDigits > 100) {
            throw new IllegalArgumentException("Invalid account number limits");
        }
        this.accounts = accounts;
        this.transactions = transactions;
        this.encryptor = encryptor;
        this.clock = clock;
        this.events = events;
        this.minDigits = minDigits;
        this.maxDigits = maxDigits;
    }

    public Created submit(UUID contributorId, Details details) {
        events.checking(ACCOUNT_SUBMISSION);
        validate(details);
        UUID paymentAccountId = UUID.randomUUID();
        String number = details.accountNumber();
        String lastFour = number.substring(number.length() - 4);
        String ifsc = details.ifscCode().toUpperCase(Locale.ROOT);
        events.progress(ACCOUNT_SUBMISSION, ENCRYPT_DETAILS);
        byte[] holder = encryptor.encrypt(paymentAccountId, "accountHolderName", details.accountHolderName().strip());
        byte[] encryptedNumber = encryptor.encrypt(paymentAccountId, "accountNumber", number);
        return transactions.executeAsContributor(contributorId, () -> {
            events.progress(ACCOUNT_SUBMISSION, LOCK_CONTRIBUTOR);
            String status = accounts.lockContributor(contributorId);
            if (!"ACTIVE".equals(status) && !"INACTIVE".equals(status)) throw new ContributorFailure.Unauthenticated();
            events.progress(ACCOUNT_SUBMISSION, INSERT_PENDING);
            accounts.insert(new PaymentAccounts.Submission(paymentAccountId, contributorId, holder, encryptedNumber,
                    lastFour, ifsc, clock.instant()));
            return new Created(paymentAccountId, lastFour, ifsc, "PENDING", "INACTIVE", false);
        });
    }

    private void validate(Details details) {
        if (details == null || details.accountHolderName() == null || details.accountHolderName().isBlank()
                || details.accountNumber() == null || details.ifscCode() == null
                || !details.ifscCode().matches("[A-Za-z]{4}0[A-Za-z0-9]{6}")) throw new ContributorFailure.InvalidInput();
        String name = details.accountHolderName().strip();
        String number = details.accountNumber();
        if (name.codePointCount(0, name.length()) > 150 || name.codePoints().anyMatch(Character::isISOControl)
                || !StandardCharsets.UTF_8.newEncoder().canEncode(name) || number.length() < minDigits
                || number.length() > maxDigits || !number.matches("[0-9]+")
                || !number.equals(details.confirmAccountNumber())) throw new ContributorFailure.InvalidInput();
        events.validated(ACCOUNT_SUBMISSION);
    }

    public Accounts list(UUID contributorId) {
        events.progress(ACCOUNT_LIST, LOAD_ACCOUNTS);
        var history = accounts.history(contributorId);
        boolean eligible = "ACTIVE".equals(history.contributorStatus())
                && history.accounts().stream().anyMatch(PaymentAccount::activeAndVerified);
        return new Accounts(history.accounts(), eligible);
    }

    public PaymentAccount review(String operatorId, UUID contributorId, UUID paymentAccountId, Review review) {
        return applyReview(operatorId, contributorId, paymentAccountId, review, null);
    }

    public record Queue(List<PaymentAccounts.ReviewRow> accounts, int page, boolean hasNext) {}
    public record Decision(String verificationStatus, String status, String reason, String revision) {
        @Override public String toString() { return "Decision[redacted]"; }
    }

    public Queue queue(String username, String filter, String page) {
        if (!username.matches("(?:[a-z0-9]{7,20})?") || !page.matches("[1-9][0-9]{0,4}")
                || !Set.of("PENDING", "ACTIVE", "BLOCKED", "INACTIVE", "REJECTED", "ALL").contains(filter)) {
            throw new ContributorFailure.InvalidInput();
        }
        int number = Integer.parseInt(page);
        int size = 20;
        var rows = accounts.queue(username, filter, (number - 1) * size, size + 1);
        return new Queue(rows.subList(0, Math.min(size, rows.size())), number, rows.size() > size);
    }

    public PaymentAccount decide(String operatorId, UUID contributorId, UUID paymentAccountId, Decision decision) {
        if (decision == null || decision.revision() == null || decision.revision().isBlank()) {
            throw new ContributorFailure.InvalidInput();
        }
        Review review = new Review(decision.verificationStatus(), decision.status(), decision.reason());
        return applyReview(operatorId, contributorId, paymentAccountId, review, decision.revision());
    }

    private PaymentAccount applyReview(String operatorId, UUID contributorId, UUID paymentAccountId,
                                       Review review, String revision) {
        events.checking(ACCOUNT_REVIEW);
        if (operatorId == null || operatorId.isBlank()) throw new ContributorFailure.Unauthenticated();
        if (review == null || review.reason() == null || review.reason().isBlank()
                || review.reason().getBytes(StandardCharsets.UTF_8).length > 300
                || review.verificationStatus() == null || review.status() == null
                || !Set.of("PENDING", "VERIFIED", "REJECTED").contains(review.verificationStatus())
                || !Set.of("ACTIVE", "BLOCKED", "INACTIVE").contains(review.status())) {
            throw new ContributorFailure.InvalidInput();
        }
        // Free text may itself contain bank information. Keep it out of plaintext audit fields.
        byte[] reason = encryptor.encrypt(paymentAccountId, "operatorReason", review.reason().strip());
        String protectedReason = "gcm:" + paymentAccountId + ":" + Base64.getEncoder().encodeToString(reason);
        return transactions.executeAsOperator(operatorId, protectedReason, () -> {
            events.progress(ACCOUNT_REVIEW, LOCK_CONTRIBUTOR);
            accounts.lockContributor(contributorId);
            events.progress(ACCOUNT_REVIEW, LOCK_ACCOUNT);
            PaymentAccount account = accounts.lockAccount(contributorId, paymentAccountId);
            events.progress(ACCOUNT_REVIEW, CHECK_TRANSITION);
            if (revision != null && !revision.equals(accounts.revision(contributorId, paymentAccountId))) {
                throw new ContributorFailure.Conflict();
            }
            checkTransition(account, review);
            Instant now = clock.instant();
            if ("ACTIVE".equals(review.status())) {
                events.progress(ACCOUNT_REVIEW, DEACTIVATE_PREVIOUS);
                accounts.deactivatePrevious(contributorId, paymentAccountId, now);
            }
            events.progress(ACCOUNT_REVIEW, UPDATE_ACCOUNT);
            return accounts.update(contributorId, paymentAccountId, review.verificationStatus(), review.status(), now);
        });
    }

    private void checkTransition(PaymentAccount account, Review review) {
        String verification = review.verificationStatus();
        String status = review.status();
        boolean sameVerification = account.verificationStatus().equals(verification);
        if (sameVerification && status.equals(account.status())) throw new ContributorFailure.Conflict();
        if (!sameVerification && !"PENDING".equals(account.verificationStatus())) throw new ContributorFailure.Conflict();
        if ("REJECTED".equals(verification) && !"INACTIVE".equals(status)) throw new ContributorFailure.Conflict();
        if ("ACTIVE".equals(status) && !"VERIFIED".equals(verification)) throw new ContributorFailure.Conflict();
        // Unblocking is a distinct approval before activation or verification.
        if ("BLOCKED".equals(account.status()) && (!sameVerification || !"INACTIVE".equals(status))) {
            throw new ContributorFailure.Conflict();
        }
        if ("BLOCKED".equals(status) && !sameVerification) throw new ContributorFailure.Conflict();
        events.validated(ACCOUNT_REVIEW);
    }
}
