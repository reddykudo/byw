package in.byw.contributor.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import com.fasterxml.jackson.annotation.JsonInclude;

public record ApiResponse<T>(
        boolean success,
        String code,
        String message,
        T data,
        List<ApiError> errors,
        String requestId,
        Instant timestamp,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, Object> metadata) {

    public record ApiError(String field, String code, String message) {}
}
