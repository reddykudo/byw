package in.byw.contributor.api;

import in.byw.contributor.history.application.InvalidHistory;
import in.byw.contributor.application.ContributorFailure;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.dao.DataAccessException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
class ApiExceptionHandler {
    private static final Logger logger = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final ApiResponses responses;

    ApiExceptionHandler(ApiResponses responses) {
        this.responses = responses;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ContributorFailure.InvalidInput.class})
    ResponseEntity<ApiResponse<Void>> invalidInput() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(ContributorFailure.Unauthenticated.class)
    ResponseEntity<ApiResponse<Void>> unauthenticated() {
        return error(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
    }

    @ExceptionHandler(ContributorFailure.Conflict.class)
    ResponseEntity<ApiResponse<Void>> conflict() {
        return error(HttpStatus.CONFLICT, "CONFLICT");
    }

    @ExceptionHandler(ContributorFailure.NotFound.class)
    ResponseEntity<ApiResponse<Void>> notFound() {
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND");
    }

    @ExceptionHandler(ContributorFailure.DeadlineExceeded.class)
    ResponseEntity<ApiResponse<Void>> deadlineExceeded() {
        return error(HttpStatus.GATEWAY_TIMEOUT, "DEADLINE_EXCEEDED");
    }

    @ExceptionHandler(InvalidHistory.class)
    ResponseEntity<ApiResponse<Void>> invalidHistory() {
        return error(HttpStatus.BAD_GATEWAY, "INVALID_UPSTREAM_RESPONSE");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handleException(Exception exception) {
        // Framework and provider exception details may contain submitted values.
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "handleException")
                .addKeyValue("step", "classifying_failure").log("contributor_step");
        if (!(exception instanceof ErrorResponse failure)) {
            return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR");
        }
        return switch (failure.getStatusCode().value()) {
            case 400 -> invalidInput();
            case 401 -> error(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED");
            case 403 -> error(HttpStatus.FORBIDDEN, "FORBIDDEN");
            case 404 -> error(HttpStatus.NOT_FOUND, "NOT_FOUND");
            case 405 -> ResponseEntity.status(405)
                    .allow(failure.getHeaders().getAllow().toArray(HttpMethod[]::new))
                    .body(responses.failure("METHOD_NOT_ALLOWED", "Method not allowed.", Map.of()));
            case 406 -> error(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE");
            case 409 -> error(HttpStatus.CONFLICT, "CONFLICT");
            case 413 -> error(HttpStatus.valueOf(413), "PAYLOAD_TOO_LARGE");
            case 415 -> error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE");
            case 502 -> error(HttpStatus.BAD_GATEWAY, "INVALID_UPSTREAM_RESPONSE");
            case 503 -> error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
            case 504 -> error(HttpStatus.GATEWAY_TIMEOUT, "DEADLINE_EXCEEDED");
            default -> error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR");
        };
    }

    @ExceptionHandler(RateLimitExceeded.class)
    ResponseEntity<ApiResponse<Void>> rateLimited(RateLimitExceeded exception) {
        long seconds = exception.retryAfterSeconds();
        return ResponseEntity.status(429).header(HttpHeaders.RETRY_AFTER, Long.toString(seconds))
                .body(responses.failure("RATE_LIMITED", "Too many requests.",
                        Map.of("retryAfterSeconds", seconds)));
    }

    @ExceptionHandler({DataAccessException.class, org.springframework.transaction.TransactionException.class,
            ContributorFailure.Unavailable.class})
    ResponseEntity<ApiResponse<Void>> serviceUnavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    private ResponseEntity<ApiResponse<Void>> error(HttpStatus status, String code) {
        logger.atDebug().addKeyValue("layer", "api").addKeyValue("operation", "error")
                .addKeyValue("step", "mapping_error").addKeyValue("status", status.value()).log("contributor_step");
        return ResponseEntity.status(status).body(responses.failure(code, status.getReasonPhrase(), Map.of()));
    }
}
