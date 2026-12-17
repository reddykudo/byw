package in.byw.payment.lifecycle;

import in.byw.payment.api.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Collections;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox & razorpay-test")
@RequestMapping("/internal/v1/payments")
class PaymentController {
    private final PaymentService service;
    private final ApiResponses responses;

    PaymentController(PaymentService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/orders/by-order/{orderId}")
    ApiResponse<?> status(@PathVariable UUID orderId, HttpServletRequest request) throws IOException {
        bodyless(request);
        return responses.success("PAYMENT_ORDER_FETCHED", "Payment order fetched.", service.status(orderId));
    }

    @GetMapping("/retry-operations/{retryOperationId}")
    ApiResponse<?> operation(@PathVariable UUID retryOperationId, HttpServletRequest request) throws IOException {
        bodyless(request);
        return responses.success("PAYMENT_RETRY_OPERATION_FETCHED", "Retry operation fetched.", service.operation(retryOperationId));
    }

    @PostMapping(path="/orders/by-order/{orderId}/retry", consumes="application/json")
    ApiResponse<?> retry(@PathVariable UUID orderId, @RequestHeader("Idempotency-Key") UUID operation,
                         @RequestBody PaymentState.Authorization body, HttpServletRequest request) {
        if (request.getQueryString() != null || Collections.list(request.getHeaders("Idempotency-Key")).size() != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = service.retry(orderId, operation, body, RequestDeadline.from(request));
        return responses.success(result.checkout() == null ? "PAYMENT_ALREADY_SUCCESSFUL" : "PAYMENT_RETRY_AUTHORIZED",
                "Payment status confirmed.", result);
    }

    private void bodyless(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }
}
