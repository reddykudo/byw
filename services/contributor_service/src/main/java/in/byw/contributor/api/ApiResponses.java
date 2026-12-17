package in.byw.contributor.api;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class ApiResponses {
    private static final Logger logger = LoggerFactory.getLogger(ApiResponses.class);

    private final Clock clock;
    private final HttpServletRequest request;

    public ApiResponses(Clock clock, HttpServletRequest request) {
        this.clock = clock;
        this.request = request;
    }

    public <T> ApiResponse<T> success(String code, String message, T data) {
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "success")
                .addKeyValue("step", "success_envelope").addKeyValue("code", code).log("contributor_step");
        return new ApiResponse<>(true, code, message, data, List.of(), requestId(), clock.instant(), Map.of());
    }

    ApiResponse<Void> failure(String code, String message, Map<String, Object> metadata) {
        logger.atInfo().addKeyValue("layer", "api").addKeyValue("operation", "failure")
                .addKeyValue("step", "failure_envelope").addKeyValue("code", code).log("contributor_step");
        var error = new ApiResponse.ApiError(null, code, message);
        return new ApiResponse<>(false, code, message, null, List.of(error), requestId(), clock.instant(), metadata);
    }

    private String requestId() {
        return (String) request.getAttribute(RequestIdFilter.HEADER);
    }
}
