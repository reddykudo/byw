package in.byw.order.history.application;

import in.byw.order.application.Deadline;
import in.byw.order.history.domain.HistoryPosition;
import in.byw.order.history.domain.SuccessfulOrder;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

public class HistoryService {
    public interface Decryptor {
        String decrypt(UUID orderId, String purpose, byte[] value);
    }

    public enum Step { READ_PAGE, READ_DETAIL, VALIDATE_ROWS, CHECK_CONSENT, HIDE_DETAILS, DECRYPT_SHARED, PAGE_READY, DETAIL_READY }
    public record Appreciation(String name, long amountInPaise) {}
    public record Appreciator(String name, String phone, String message, boolean anonymous) {
        @Override public String toString() { return "Appreciator[redacted]"; }
    }
    public record Transaction(UUID orderId, Appreciation appreciation, Appreciator appreciator,
                              String paymentStatus, Instant createdAt, Instant completedAt) {}
    public record Page(List<Transaction> transactions, HistoryPosition next) {}
    public static final class NotFound extends RuntimeException {}

    private final HistoryReader orders;
    private final Decryptor decryptor;
    private final java.util.function.Consumer<Step> events;

    public HistoryService(HistoryReader orders, Decryptor decryptor, java.util.function.Consumer<Step> events) {
        this.orders = orders;
        this.decryptor = decryptor;
        this.events = events;
    }

    public Page list(UUID contributorId, int limit, HistoryPosition before, Deadline deadline) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid history limit");
        deadline.remaining();
        events.accept(Step.READ_PAGE);
        var rows = orders.list(contributorId, before, limit + 1);
        events.accept(Step.VALIDATE_ROWS);
        var seen = new HashSet<UUID>();
        HistoryPosition previous = before;
        for (var row : rows) {
            row.validate(contributorId);
            if (!seen.add(row.orderId()) || !row.position().follows(previous)) {
                throw new IllegalStateException("Invalid history ordering");
            }
            previous = row.position();
        }

        // Validate the entire projection before decryption. Never decrypt the lookahead.
        int count = Math.min(rows.size(), limit);
        var transactions = new ArrayList<Transaction>(count);
        for (int index = 0; index < count; index++) {
            transactions.add(transaction(rows.get(index), deadline));
        }
        HistoryPosition next = rows.size() > limit ? rows.get(limit - 1).position() : null;
        deadline.remaining();
        events.accept(Step.PAGE_READY);
        return new Page(List.copyOf(transactions), next);
    }

    public Transaction detail(UUID contributorId, UUID orderId, Deadline deadline) {
        deadline.remaining();
        events.accept(Step.READ_DETAIL);
        var row = orders.detail(contributorId, orderId).orElseThrow(NotFound::new);
        events.accept(Step.VALIDATE_ROWS);
        row.validate(contributorId);
        if (!orderId.equals(row.orderId())) throw new IllegalStateException("Unexpected historical order");
        var result = transaction(row, deadline);
        deadline.remaining();
        events.accept(Step.DETAIL_READY);
        return result;
    }

    private Transaction transaction(SuccessfulOrder row, Deadline deadline) {
        deadline.remaining();
        var item = new Appreciation(row.itemName(), row.amountInPaise());
        events.accept(Step.CHECK_CONSENT);
        Appreciator person;
        if (!row.sharingConsent()) {
            events.accept(Step.HIDE_DETAILS);
            person = new Appreciator(null, null, null, true);
        } else {
            events.accept(Step.DECRYPT_SHARED);
            String name = decrypt(row.orderId(), "name", row.name());
            String phone = decrypt(row.orderId(), "phone", row.phone());
            String message = decrypt(row.orderId(), "message", row.message());
            person = new Appreciator(name, phone, message, name == null && phone == null && message == null);
        }
        return new Transaction(row.orderId(), item, person, row.status(), row.createdAt(), row.completedAt());
    }

    private String decrypt(UUID orderId, String field, byte[] value) {
        return value == null ? null : decryptor.decrypt(orderId, field, value);
    }
}
