package in.byw.order.investigation;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("sandbox")
public class TransactionService {
    private static final int SIZE = 20;
    private final TransactionRepository repository;

    TransactionService(TransactionRepository repository) {
        this.repository = repository;
    }

    public record Order(UUID orderId, UUID contributorId, String status, String itemName, long priceInPaise,
            int commissionRateBps, long commissionInPaise, long entitlementInPaise, long feeInPaise,
            long taxInPaise, long totalInPaise, long appliedRevision, Instant createdAt, Instant expiresAt,
            Instant completedAt) {}
    public record Page(List<Order> orders, int page, boolean hasNext) {}

    Page search(UUID orderId, UUID contributorId, String status, String page) {
        if (!Set.of("ALL","CREATED","PAYMENT_PENDING","SUCCESSFUL","EXPIRED").contains(status)
                || !page.matches("[1-9][0-9]{0,4}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int number = Integer.parseInt(page);
        try {
            var rows = repository.search(orderId, contributorId, status, (number - 1) * SIZE, SIZE + 1);
            return new Page(rows.subList(0, Math.min(rows.size(), SIZE)), number, rows.size() > SIZE);
        } catch (SQLException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
