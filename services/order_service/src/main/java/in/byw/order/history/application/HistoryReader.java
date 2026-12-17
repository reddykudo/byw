package in.byw.order.history.application;

import in.byw.order.history.domain.HistoryPosition;
import in.byw.order.history.domain.SuccessfulOrder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface HistoryReader {
    List<SuccessfulOrder> list(UUID contributorId, HistoryPosition before, int maxRows);
    Optional<SuccessfulOrder> detail(UUID contributorId, UUID orderId);

    final class Unavailable extends RuntimeException {}
}
