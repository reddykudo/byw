package in.byw.contributor.history.adapter.http;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.history.application.InvalidHistory;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

final class HistoryTransport {
    private static final Logger logger = LoggerFactory.getLogger(HistoryTransport.class);
    private static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(5);
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final JsonMapper mapper;
    private final String callerKey;

    HistoryTransport(JsonMapper mapper, String callerKey) {
        this.mapper = mapper;
        this.callerKey = callerKey;
    }

    <T> T fetch(URI endpoint, Object body, String requestId, RequestDeadline deadline,
                String expectedCode, TypeReference<ApiResponse<T>> responseType) {
        Duration remaining = deadline.remaining();
        logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                .addKeyValue("step", "building_request").addKeyValue("remainingMs", remaining.toMillis())
                .addKeyValue("method", body == null ? "GET" : "POST").log("contributor_step");
        var request = HttpRequest.newBuilder(endpoint)
                .timeout(remaining.compareTo(RESPONSE_TIMEOUT) < 0 ? remaining : RESPONSE_TIMEOUT)
                .header("X-Internal-API-Key", callerKey).header("X-Request-ID", requestId);
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
        }
        // expectedCode is a local constant. The URL and response can contain personal data.
        logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                .addKeyValue("step", "sending").log("upstream_request_started");
        HttpResponse<byte[]> response = send(request.build(), expectedCode);
        logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                .addKeyValue("step", "received").addKeyValue("status", response.statusCode())
                .log("upstream_response_received");
        deadline.remaining();
        if (response.statusCode() == 404) {
            if ("TRANSACTION_FETCHED".equals(expectedCode)) throw new ContributorFailure.NotFound();
            // Order already confirmed ownership. A missing ledger row is inconsistent upstream data.
            throw new InvalidHistory();
        }
        if (response.statusCode() == 429 || response.statusCode() == 503) throw new ContributorFailure.Unavailable();
        if (response.statusCode() == 504) throw new ContributorFailure.DeadlineExceeded();
        if (response.statusCode() != 200) throw new InvalidHistory();

        ApiResponse<T> envelope;
        try {
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "decoding_envelope").log("contributor_step");
            envelope = mapper.readValue(response.body(), responseType);
        } catch (RuntimeException malformed) {
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "unreadable").log("upstream_response_unreadable");
            throw new InvalidHistory();
        }
        if (envelope == null || !envelope.success() || !expectedCode.equals(envelope.code()) || envelope.data() == null) {
            logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "envelope_rejected").log("contributor_step");
            throw new InvalidHistory();
        }
        logger.atDebug().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                .addKeyValue("step", "envelope_validated").log("contributor_step");
        return envelope.data();
    }

    private HttpResponse<byte[]> send(HttpRequest request, String expectedCode) {
        try {
            return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (HttpTimeoutException timeout) {
            logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "timed_out").log("upstream_request_timed_out");
            throw new ContributorFailure.DeadlineExceeded();
        } catch (InterruptedException interrupted) {
            logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "interrupted").log("upstream_request_interrupted");
            Thread.currentThread().interrupt();
            throw new ContributorFailure.Unavailable();
        } catch (IOException failure) {
            logger.atInfo().addKeyValue("layer", "client").addKeyValue("operation", expectedCode)
                    .addKeyValue("step", "failed").log("upstream_request_failed");
            throw new InvalidHistory();
        }
    }
}
