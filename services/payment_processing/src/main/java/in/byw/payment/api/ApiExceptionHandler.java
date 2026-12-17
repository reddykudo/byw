package in.byw.payment.api;

import java.util.Map;
import in.byw.payment.application.PaymentFailure;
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
    private final ApiResponses responses;

    ApiExceptionHandler(ApiResponses responses) {
        this.responses = responses;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiResponse<Void>> invalidInput() {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler(PaymentFailure.class)
    ResponseEntity<ApiResponse<Void>> paymentFailure(PaymentFailure failure) {
        HttpStatus status = switch (failure.reason()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND, PAYMENT_ORDER_NOT_FOUND, PAYMENT_RETRY_OPERATION_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case SERVICE_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case DEADLINE_EXCEEDED -> HttpStatus.GATEWAY_TIMEOUT;
            case INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
            case CONFLICT, PAYMENT_RETRY_NOT_ALLOWED, PAYMENT_RETRY_IN_PROGRESS, PAYMENT_ORDER_EXPIRED,
                 PAYMENT_SNAPSHOT_MISMATCH -> HttpStatus.CONFLICT;
        };
        return error(status, failure.reason().name());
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
        return ResponseEntity.status(status).body(responses.failure(code, status.getReasonPhrase(), Map.of()));
    }
}
