package in.byw.payment.api;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "logging.level.in.byw.payment=DEBUG")
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
@Import(ApiHttpTest.Probe.class)
class ApiHttpTest {
    private static final String PATH = "/probe/550E8400-E29B-41D4-A716-446655440002";
    @Autowired WebApplicationContext context;
    @Autowired JsonMapper mapper;
    @Autowired RequestIdFilter filter;
    MockMvc mvc;

    @Autowired io.micrometer.core.instrument.MeterRegistry registry;

    @Test
    void telemetryExcludesRequestValuesAndExceptionMessages(org.springframework.boot.test.system.CapturedOutput output)
            throws Exception {
        var response = mvc.perform(post(PATH).header("Authorization", "secret-placeholder")
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":500}"))
                .andReturn().getResponse();
        assertEquals(500, response.getStatus());
        String logs = output.getAll();
        assertTrue(logs.contains("payment_request_finished"));
        assertTrue(logs.contains(response.getHeader("X-Request-ID")));
        assertFalse(logs.contains("secret-placeholder"));
        assertFalse(logs.contains("sensitive detail"));
        var timer = registry.get("payment.operation").tag("operation", "ApiExceptionHandler.handleException").timer();
        assertTrue(timer.count() > 0);
        assertEquals(3, timer.getId().getTags().size());
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filter).build();
    }

    @RestController
    static class Probe {
        private final ApiResponses responses;

        Probe(ApiResponses responses) {
            this.responses = responses;
        }

        record Body(int status) {}

        @PostMapping(path = "/probe/{id}", consumes = "application/json")
        ApiResponse<UUID> respond(@PathVariable UUID id, @RequestBody Body body) {
            if (body.status() == 500) {
                throw new IllegalStateException("sensitive detail");
            }
            if (body.status() == 429) {
                throw new RateLimitExceeded(Duration.ofMillis(2001));
            }
            if (body.status() != 200) {
                throw new ResponseStatusException(HttpStatus.valueOf(body.status()), "sensitive detail");
            }
            return responses.success("OK", "Accepted.", id);
        }
    }

    @Test
    void returnsSevenFieldsWithFreshCorrelationIdAndSafeHeaders() throws Exception {
        var response = mvc.perform(post(PATH).header("X-Request-ID", "client")
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":200}")).andReturn().getResponse();
        assertEquals(200, response.getStatus());
        var body = mapper.readTree(response.getContentAsString());
        assertEquals(7, body.size());
        assertTrue(body.get("success").asBoolean());
        assertTrue(body.get("errors").isEmpty());
        assertEquals("550e8400-e29b-41d4-a716-446655440002", body.get("data").asString());
        String requestId = response.getHeader("X-Request-ID");
        assertEquals(4, UUID.fromString(requestId).version());
        assertEquals(requestId, body.get("requestId").asString());
        Instant.parse(body.get("timestamp").asString());
        assertEquals("no-store", response.getHeader("Cache-Control"));
        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        assertNull(MDC.get("requestId"));
    }

    @Test
    void onlyForwardsOneSafeIdFromTrustedIngress() throws Exception {
        MockMvc trusted = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(new RequestIdFilter(true)).build();
        for (String[] headers : new String[][] {{"internal-123"}, {"one", "two"}, {"invalid id"}}) {
            var response = trusted.perform(post(PATH).header("X-Request-ID", (Object[]) headers)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"status\":500}"))
                    .andReturn().getResponse();
            assertFailure(500, response);
            String requestId = response.getHeader("X-Request-ID");
            if (headers.length == 1 && headers[0].equals("internal-123")) {
                assertEquals("internal-123", requestId);
            } else {
                assertEquals(4, UUID.fromString(requestId).version());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"1-2-3-4-5", "550e8400-e29b-11d4-a716-446655440002",
            "550e8400-e29b-41d4-0716-446655440002", " 550e8400-e29b-41d4-a716-446655440002"})
    void rejectsMalformedPathIdentifiers(String id) throws Exception {
        assertFailure(400, mvc.perform(post("/probe/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":200}")).andReturn().getResponse());
    }

    @Test
    void rejectsMalformedJsonAndWrongMediaType() throws Exception {
        assertFailure(400, mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":200,\"status\":201}")).andReturn().getResponse());
        assertFailure(415, mvc.perform(post(PATH).contentType(MediaType.TEXT_PLAIN)
                .content("sensitive detail")).andReturn().getResponse());
        var response = mvc.perform(get(PATH)).andReturn().getResponse();
        assertFailure(405, response);
        assertTrue(response.getHeader("Allow").contains("POST"));
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 409, 413, 415, 429, 500, 502, 503, 504})
    void hidesExceptionDetailsAndPreservesStatus(int status) throws Exception {
        var response = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":" + status + "}")).andReturn().getResponse();
        assertFailure(status, response);
        if (status == 429) {
            assertEquals("3", response.getHeader("Retry-After"));
            assertEquals(3, mapper.readTree(response.getContentAsString()).at("/metadata/retryAfterSeconds").asInt());
        }
    }

    private void assertFailure(int status, MockHttpServletResponse response) throws Exception {
        assertEquals(status, response.getStatus());
        String json = response.getContentAsString();
        assertFalse(json.contains("sensitive detail"));
        var body = mapper.readTree(json);
        assertFalse(body.get("success").asBoolean());
        assertTrue(body.get("data").isNull());
        assertEquals(body.get("code"), body.at("/errors/0/code"));
        assertEquals(response.getHeader("X-Request-ID"), body.get("requestId").asString());
        assertNull(MDC.get("requestId"));
    }
}
