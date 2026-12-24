package in.byw.contributor.operator.application;

import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.auth.application.PasswordHashing;
import in.byw.contributor.operator.application.OperatorStore.Contributor;
import in.byw.contributor.profile.application.ProfileImages;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class ContributorManagementService {
    public record Onboard(String username, String fullName, String email, String primaryPhone, String secondaryPhone,
                          UUID categoryId, String biography, String picture, String reason) {
        @Override public String toString() { return "Onboard[redacted]"; }
    }
    public record Edit(String fullName, UUID categoryId, Long version, String reason) {
        @Override public String toString() { return "Edit[redacted]"; }
    }
    public record Status(String status, Long version, String reason) {
        @Override public String toString() { return "Status[redacted]"; }
    }
    public record Reset(Long version, String reason) {
        @Override public String toString() { return "Reset[redacted]"; }
    }
    public record Credentials(UUID contributorId, String initialPassword) {
        @Override public String toString() { return "Credentials[redacted]"; }
    }
    public record Page(List<Contributor> contributors, boolean hasMore) {}

    private final OperatorStore store;
    private final ContributorTransactions transactions;
    public interface ContactProtection {
        byte[] encrypt(UUID id, String purpose, String value);
        byte[] email(String value);
        byte[] phone(String value);
    }

    private final ContactProtection protection;
    private final PasswordHashing passwords;
    private final ProfileImages images;
    private final SecureRandom random = new SecureRandom();

    public ContributorManagementService(OperatorStore store, ContributorTransactions transactions,
            ContactProtection protection, PasswordHashing passwords, ProfileImages images) {
        this.store = store;
        this.transactions = transactions;
        this.protection = protection;
        this.passwords = passwords;
        this.images = images;
    }

    public List<OperatorStore.Category> categories() { return store.categories(); }
    public Contributor details(UUID id) { return store.find(id, false); }

    public Page search(String prefix, int page) {
        require(prefix.matches("[a-z0-9]{0,20}") && page >= 0 && page <= 10000);
        var rows = store.search(prefix, page * 20);
        return new Page(rows.subList(0, Math.min(20, rows.size())), rows.size() > 20);
    }

    public Credentials onboard(String operator, Onboard input) {
        UUID id = UUID.randomUUID();
        String reason = protect(id, input.reason());
        String name = required(input.fullName(), 150);
        require(input.categoryId() != null && input.username() != null && input.username().matches("[a-z0-9]{7,20}"));
        require(input.biography() == null || input.biography().length() <= 100 && !hasControl(input.biography()));
        var contacts = contacts(id, input);
        byte[] picture = decodePicture(input.picture());
        String password = generatePassword();
        String hash = passwords.encode(password);
        return transactions.executeAsOperator(operator, reason, () -> {
            store.create(id, name, input.username(), input.categoryId(), contacts, hash);
            String key = images.store(picture);
            transactions.afterRollback(() -> images.discard(key));
            store.profile(id, key, input.biography());
            return new Credentials(id, password);
        });
    }

    private OperatorStore.Contacts contacts(UUID id, Onboard input) {
        String email = required(input.email(), 254).toLowerCase(Locale.ROOT);
        require(email.matches("[^@\\s]+@[^@\\s]+[.][^@\\s]+") && email.getBytes(StandardCharsets.UTF_8).length <= 254);
        String primary = input.primaryPhone();
        String secondary = input.secondaryPhone();
        require(primary != null && primary.matches("[+]91[6-9][0-9]{9}"));
        require(secondary == null || secondary.matches("[+]91[6-9][0-9]{9}") && !secondary.equals(primary));
        return new OperatorStore.Contacts(protection.encrypt(id, "email", email), protection.email(email),
                protection.encrypt(id, "primary_phone", primary), protection.phone(primary),
                secondary == null ? null : protection.encrypt(id, "secondary_phone", secondary));
    }

    private static byte[] decodePicture(String picture) {
        require(picture != null && !picture.isEmpty() && picture.length() <= 6990508);
        try {
            byte[] bytes = Base64.getDecoder().decode(picture);
            require(bytes.length <= 5 * 1024 * 1024);
            return bytes;
        } catch (IllegalArgumentException invalid) {
            throw new ContributorFailure.InvalidInput();
        }
    }

    public Contributor edit(String operator, UUID id, Edit input) {
        String name = required(input.fullName(), 150);
        require(input.categoryId() != null);
        return transactions.executeAsOperator(operator, protect(id, input.reason()), () -> {
            var current = lock(id, input.version());
            if (name.equals(current.fullName()) && current.categoryId().equals(input.categoryId())) {
                throw new ContributorFailure.Conflict();
            }
            store.edit(id, name, input.categoryId());
            return store.find(id, false);
        });
    }

    public Contributor changeStatus(String operator, UUID id, Status input) {
        String next = input.status();
        require(next != null && Set.of("BLOCKED", "ACTIVE", "INACTIVE").contains(next));
        return transactions.executeAsOperator(operator, protect(id, input.reason()), () -> {
            String current = lock(id, input.version()).status();
            if (current.equals(next) || current.equals("BLOCKED") && !next.equals("INACTIVE")) {
                throw new ContributorFailure.Conflict();
            }
            store.status(id, next);
            if (next.equals("BLOCKED")) store.revokeSessions(id);
            return store.find(id, false);
        });
    }

    public Credentials reset(String operator, UUID id, Reset input) {
        String reason = protect(id, input.reason());
        String password = generatePassword();
        String hash = passwords.encode(password);
        return transactions.executeAsOperator(operator, reason, () -> {
            lock(id, input.version());
            store.reset(id, hash);
            store.revokeSessions(id);
            return new Credentials(id, password);
        });
    }

    private Contributor lock(UUID id, Long version) {
        require(version != null && version >= 0);
        var current = store.find(id, true);
        if (current.version() != version) throw new ContributorFailure.Conflict();
        return current;
    }

    private String protect(UUID id, String reason) {
        String value = required(reason, 200);
        require(value.getBytes(StandardCharsets.UTF_8).length <= 240);
        return "gcm:" + id + ":" + Base64.getEncoder().encodeToString(protection.encrypt(id, "operatorReason", value));
    }

    private String generatePassword() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String required(String value, int max) {
        require(value != null && !value.isBlank() && value.length() <= max && !hasControl(value));
        return value.strip();
    }

    private static boolean hasControl(String value) { return value.chars().anyMatch(Character::isISOControl); }

    private static void require(boolean valid) {
        if (!valid) throw new ContributorFailure.InvalidInput();
    }
}
