package in.byw.contributor;

import in.byw.contributor.application.ContributorTransactions;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"management.server.port=0", "ORDER_BASE_URL=http://127.0.0.1:8082"})
@ActiveProfiles("sandbox")
class ContributorSandboxIT {
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void publicLookupRecordsAllLayersAndManagementUsesSeparateListener(
            @Value("${local.server.port}") int applicationPort,
            @Value("${local.management.port}") int managementPort) throws Exception {
        var lookup = get(applicationPort, "/api/v1/public/contributors/dummyuser");
        assertTrue(lookup.statusCode() == 200 || lookup.statusCode() == 404);
        String path = "/actuator/metrics/contributor.operation";
        assertEquals(404, get(applicationPort, path).statusCode());
        var metrics = get(managementPort, path);
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("PublicProfileController."));
        assertTrue(metrics.body().contains("PublicProfileService."));
        assertTrue(metrics.body().contains("PublicProfileRepository."));
        assertFalse(metrics.body().contains("dummyuser"));
    }

    @Test
    void auditActorIsScopedToTheWriteTransaction(@Autowired ContributorTransactions transactions,
                                                 @Autowired JdbcTemplate jdbc) {
        UUID contributorId = UUID.randomUUID();
        String context = """
                SELECT current_setting('app.actor_type') || '/' || current_setting('app.actor_id')
                    || '/' || current_setting('app.request_id')
                """;
        try (var ignored = MDC.putCloseable("requestId", "sandbox-check")) {
            assertEquals("SYSTEM/Contributor/sandbox-check",
                    transactions.executeLogin(() -> jdbc.queryForObject(context, String.class)));
            assertEquals("CONTRIBUTOR/" + contributorId + "/sandbox-check",
                    transactions.executeAsContributor(contributorId, () -> jdbc.queryForObject(context, String.class)));
        }
        assertNull(jdbc.queryForObject("SELECT nullif(current_setting('app.actor_id', true), '')", String.class));
    }

    private HttpResponse<String> get(int port, String path) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + port + path);
        return client.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
