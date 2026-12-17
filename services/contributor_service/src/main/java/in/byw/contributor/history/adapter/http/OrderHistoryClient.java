package in.byw.contributor.history.adapter.http;

import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.history.application.OrderHistory;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox")
class OrderHistoryClient implements OrderHistory {

    private final HistoryTransport transport;
    private final URI orderBaseUrl;

    OrderHistoryClient(JsonMapper mapper, @Value("${ORDER_BASE_URL}") URI orderBaseUrl,
                       @Value("${CONTRIBUTOR_TO_ORDER_KEY}") String callerKey) {
        if (!callerKey.matches("[A-Za-z0-9_-]{43,128}") || orderBaseUrl.getHost() == null
                || orderBaseUrl.getUserInfo() != null) {
            throw new IllegalStateException("Invalid Order client configuration");
        }
        this.transport = new HistoryTransport(mapper, callerKey);
        this.orderBaseUrl = orderBaseUrl;
    }

    @Override
    public TransactionPage list(UUID contributorId, int limit, String cursor, String requestId, RequestDeadline deadline) {
        String query = "?limit=" + limit + (cursor == null ? "" : "&cursor="
                + URLEncoder.encode(cursor, StandardCharsets.UTF_8));
        URI endpoint = orderBaseUrl.resolve("/internal/v1/contributors/" + contributorId + "/transactions" + query);
        return transport.fetch(endpoint, null, requestId, deadline,
                "TRANSACTIONS_FETCHED", new TypeReference<>() {});
    }

    @Override
    public OrderTransaction detail(UUID contributorId, UUID orderId, String requestId, RequestDeadline deadline) {
        URI endpoint = orderBaseUrl.resolve("/internal/v1/contributors/" + contributorId
                + "/transactions/" + orderId);
        return transport.fetch(endpoint, null, requestId, deadline,
                "TRANSACTION_FETCHED", new TypeReference<>() {});
    }
}
