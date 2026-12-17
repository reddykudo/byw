package in.byw.contributor.history.adapter.http;

import com.fasterxml.jackson.annotation.JsonProperty;
import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.history.application.PaymentHistory;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Component
@Profile("sandbox")
class PaymentHistoryClient implements PaymentHistory {
    private record BatchRequest(List<UUID> orderIds) {}

    // Keep optional envelope metadata independent of mandatory financial fields.
    private interface Amounts {
        @JsonProperty(required = true) long grossAppreciationInPaise();
        @JsonProperty(required = true) long platformCommissionInPaise();
        @JsonProperty(required = true) long netEarningsInPaise();
    }

    private interface Totals extends Amounts {
        @JsonProperty(required = true) long transactionCount();
    }

    private final HistoryTransport transport;
    private final URI paymentBaseUrl;

    PaymentHistoryClient(JsonMapper mapper, @Value("${PAYMENT_BASE_URL}") URI paymentBaseUrl,
                         @Value("${CONTRIBUTOR_TO_PAYMENT_KEY}") String callerKey) {
        if (!callerKey.matches("[A-Za-z0-9_-]{43,128}") || paymentBaseUrl.getHost() == null
                || paymentBaseUrl.getUserInfo() != null) {
            throw new IllegalStateException("Invalid Payment client configuration");
        }
        var financialMapper = mapper.rebuild()
                .addMixIn(FinancialTransaction.class, Amounts.class)
                .addMixIn(DashboardSummary.class, Totals.class).build();
        this.transport = new HistoryTransport(financialMapper, callerKey);
        this.paymentBaseUrl = paymentBaseUrl;
    }

    @Override
    public BatchSummary batch(UUID contributorId, List<UUID> orderIds, String requestId, RequestDeadline deadline) {
        URI endpoint = paymentBaseUrl.resolve("/internal/v1/contributors/" + contributorId
                + "/transactions/financial-summary");
        return transport.fetch(endpoint, new BatchRequest(orderIds), requestId, deadline,
                "TRANSACTION_FINANCIAL_SUMMARY_FETCHED", new TypeReference<>() {});
    }

    @Override
    public DashboardSummary dashboard(UUID contributorId, Instant periodStart, Instant periodEnd,
                               String requestId, RequestDeadline deadline) {
        String query = periodStart == null ? "" : "?periodStart=" + periodStart + "&periodEnd=" + periodEnd;
        URI endpoint = paymentBaseUrl.resolve("/internal/v1/contributors/" + contributorId
                + "/financial-summary" + query);
        return transport.fetch(endpoint, null, requestId, deadline,
                "FINANCIAL_SUMMARY_FETCHED", new TypeReference<>() {});
    }
}
