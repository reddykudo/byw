package in.byw.order.api;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

@Component
public class ApiResponses {
    private final Clock clock;
    private final HttpServletRequest request;

    public ApiResponses(Clock clock, HttpServletRequest request) {
        this.clock = clock;
        this.request = request;
    }

    public <T> ApiResponse<T> success(String code, String message, T data) {
        return new ApiResponse<>(true, code, message, data, List.of(), requestId(), clock.instant(), Map.of());
    }

    public ApiResponse<Void> failure(String code, String message, Map<String, Object> metadata) {
        var error = new ApiResponse.ApiError(null, code, message);
        return new ApiResponse<>(false, code, message, null, List.of(error), requestId(), clock.instant(), metadata);
    }

    private String requestId() {
        return (String) request.getAttribute(RequestIdFilter.HEADER);
    }
}
