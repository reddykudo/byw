package in.byw.payment.summary;

import in.byw.payment.api.ApiResponse;
import in.byw.payment.api.ApiResponses;
import in.byw.payment.api.RequestDeadline;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

@RestController
@Profile("sandbox")
@RequestMapping("/internal/v1/contributors/{contributorId}")
class FinancialSummaryController {
    record BatchRequest(List<UUID> orderIds) {}

    private final FinancialSummaryService service;
    private final ApiResponses responses;
    private final JsonMapper mapper;

    FinancialSummaryController(FinancialSummaryService service, ApiResponses responses, JsonMapper mapper) {
        this.service = service;
        this.responses = responses;
        this.mapper = mapper;
    }

    @PostMapping(path="/transactions/financial-summary", consumes="application/json")
    ApiResponse<?> batch(@PathVariable UUID contributorId, HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ResponseStatusException(BAD_REQUEST);
        byte[] raw = request.getInputStream().readNBytes(8193);
        if (raw.length > 8192) throw new ResponseStatusException(org.springframework.http.HttpStatus.valueOf(413));
        BatchRequest body;
        try {
            body = mapper.readValue(raw, BatchRequest.class);
        } catch (JacksonException malformed) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        if (body == null) throw new ResponseStatusException(BAD_REQUEST);
        LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("operation","batch").log("Decoded financial summary request");
        var batch = service.batch(contributorId, body.orderIds());
        RequestDeadline.from(request).remaining();
        return responses.success("TRANSACTION_FINANCIAL_SUMMARY_FETCHED", "Transaction financial summary fetched.", batch);
    }

    @GetMapping("/financial-summary")
    ApiResponse<?> dashboard(@PathVariable UUID contributorId, HttpServletRequest request) throws IOException {
        if (request.getInputStream().read() != -1) throw new ResponseStatusException(BAD_REQUEST);
        var parameters = request.getParameterMap();
        if (!parameters.isEmpty() && !parameters.keySet().equals(Set.of("periodStart","periodEnd"))) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        Instant start = instant(parameters.get("periodStart"));
        Instant end = instant(parameters.get("periodEnd"));
        LoggerFactory.getLogger(getClass()).atDebug().addKeyValue("operation","dashboard").log("Decoded financial summary request");
        var summary = service.dashboard(contributorId, start, end);
        RequestDeadline.from(request).remaining();
        return responses.success("FINANCIAL_SUMMARY_FETCHED", "Financial summary fetched.", summary);
    }

    private Instant instant(String[] values) {
        if (values == null) return null;
        if (values.length != 1 || !values[0].endsWith("Z")) throw new ResponseStatusException(BAD_REQUEST);
        try {
            return Instant.parse(values[0]);
        } catch (DateTimeParseException malformed) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
    }
}
