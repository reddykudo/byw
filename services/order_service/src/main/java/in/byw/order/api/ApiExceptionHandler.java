package in.byw.order.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.catalogue.application.CatalogueFailure;
import in.byw.order.creation.application.CreationFailure;
import in.byw.order.lifecycle.application.OrderProblem;
import java.util.Map;
import in.byw.order.catalogue.application.PricingService;
import in.byw.order.history.adapter.web.HistoryController;
import in.byw.order.history.application.HistoryReader;
import in.byw.order.history.application.HistoryService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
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

    @ExceptionHandler({PricingService.Invalid.class, HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> invalidInput() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(PricingService.Conflict.class)
    ResponseEntity<ApiResponse<Void>> pricingConflict() {
        return error(HttpStatus.CONFLICT, "CONFLICT");
    }

    @ExceptionHandler(PricingService.Unavailable.class)
    ResponseEntity<ApiResponse<Void>> pricingUnavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    @ExceptionHandler(CatalogueFailure.class)
    ResponseEntity<ApiResponse<Void>> catalogueFailure(CatalogueFailure failure) {
        if (failure instanceof CatalogueFailure.ItemUnavailable) return error(HttpStatus.NOT_FOUND, "NOT_FOUND");
        if (failure instanceof CatalogueFailure.InvalidEstimate) return error(HttpStatus.BAD_GATEWAY, "INVALID_UPSTREAM_RESPONSE");
        if (failure instanceof CatalogueFailure.Timeout) return error(HttpStatus.GATEWAY_TIMEOUT, "DEADLINE_EXCEEDED");
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    @ExceptionHandler(OrderProblem.class)
    ResponseEntity<ApiResponse<Void>> lifecycleFailure(OrderProblem problem) {
        return error(HttpStatus.valueOf(problem.status), problem.getMessage());
    }

    @ExceptionHandler(CreationFailure.class)
    ResponseEntity<ApiResponse<Void>> creationFailure(CreationFailure failure) {
        return switch (failure.reason()) {
            case CONTRIBUTOR_NOT_FOUND -> error(HttpStatus.NOT_FOUND, "CONTRIBUTOR_NOT_FOUND");
            case NOT_FOUND -> error(HttpStatus.NOT_FOUND, "NOT_FOUND");
            case CONFLICT -> error(HttpStatus.CONFLICT, "CONFLICT");
            case INVALID_RESPONSE -> error(HttpStatus.BAD_GATEWAY, "INVALID_UPSTREAM_RESPONSE");
            case UNAVAILABLE -> error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
            case TIMEOUT -> error(HttpStatus.GATEWAY_TIMEOUT, "DEADLINE_EXCEEDED");
        };
    }

    @ExceptionHandler(HistoryController.InvalidCursor.class)
    ResponseEntity<ApiResponse<Void>> invalidCursor() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_CURSOR");
    }

    @ExceptionHandler(HistoryService.NotFound.class)
    ResponseEntity<ApiResponse<Void>> transactionNotFound() {
        return error(HttpStatus.NOT_FOUND, "TRANSACTION_NOT_FOUND");
    }

    @ExceptionHandler(HistoryReader.Unavailable.class)
    ResponseEntity<ApiResponse<Void>> historyUnavailable() {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiResponse<Void>> handleException(Exception exception) {
        // Framework and provider exception details may contain submitted values.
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

    private ResponseEntity<ApiResponse<Void>> error(HttpStatus status, String code) {
        logger.atInfo()
                .addKeyValue("layer", "web").addKeyValue("operation", "errorResponse")
                .addKeyValue("step", "mapped").addKeyValue("code", code).log("order_step");
        return ResponseEntity.status(status).body(responses.failure(code, status.getReasonPhrase(), Map.of()));
    }
}
