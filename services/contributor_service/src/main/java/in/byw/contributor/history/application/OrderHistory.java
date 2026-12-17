package in.byw.contributor.history.application;

import in.byw.contributor.application.RequestDeadline;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OrderHistory {
    record Appreciation(String name, long amountInPaise) {}
    record Appreciator(String name, String phone, String message, boolean anonymous) {}
    record OrderTransaction(UUID orderId, Appreciation appreciation, Appreciator appreciator,
                            String paymentStatus, Instant createdAt, Instant completedAt) {}
    record Pagination(int limit, boolean hasMore, String nextCursor) {}
    record TransactionPage(List<OrderTransaction> transactions, Pagination pagination) {}

    TransactionPage list(UUID contributorId, int limit, String cursor, String requestId, RequestDeadline deadline);

    OrderTransaction detail(UUID contributorId, UUID orderId, String requestId, RequestDeadline deadline);
}
