package in.byw.order.lifecycle.adapter.web;

import in.byw.order.api.*;
import in.byw.order.lifecycle.application.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("sandbox & razorpay-test")
class OrderController {
    private static final org.slf4j.Logger logger = org.slf4j.LoggerFactory.getLogger(OrderController.class);
    private final OrderStatusService status;
    private final RetryService retries;
    private final ApiResponses responses;
    private final OrderBudget reads = new OrderBudget(30);
    private final OrderBudget attempts = new OrderBudget(5);

    OrderController(OrderStatusService status, RetryService retries, ApiResponses responses) {
        this.status = status;
        this.retries = retries;
        this.responses = responses;
    }

    @GetMapping("/api/v1/orders/{orderId}")
    ApiResponse<?> fetch(@PathVariable UUID orderId, HttpServletRequest request) throws IOException {
        var deadline = new RequestDeadline(Duration.ofSeconds(15));
        reads.consume(orderId, request.getRemoteAddr(), System.nanoTime());
        validate(request, 4096);
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "status")
                .addKeyValue("orderId", orderId).log("validated");
        var data = status.fetch(orderId, (String) request.getAttribute("X-Request-ID"), deadline);
        return responses.success("ORDER_FETCHED", "Order fetched.", data);
    }

    @PostMapping("/api/v1/orders/{orderId}/retry")
    ResponseEntity<ApiResponse<RetryService.Result>> retry(@PathVariable UUID orderId, HttpServletRequest request)
            throws IOException {
        var deadline = new RequestDeadline(Duration.ofSeconds(30));
        attempts.consume(orderId, null, System.nanoTime());
        validate(request, 1024);
        var headers = request.getHeaders("Idempotency-Key");
        String key = headers.hasMoreElements() ? headers.nextElement() : "";
        if (headers.hasMoreElements() || !key.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")) {
            throw new OrderProblem(400, "INVALID_IDEMPOTENCY_KEY");
        }
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "retry")
                .addKeyValue("orderId", orderId).log("validated");
        var result = retries.retry(orderId, UUID.fromString(key), (String) request.getAttribute("X-Request-ID"), deadline);
        return switch (result.paymentStatus()) {
            case "PROCESSING" -> ResponseEntity.accepted().body(responses.success(
                    "PAYMENT_RETRY_PROCESSING", "Payment retry processing.", result));
            case "SUCCESSFUL" -> ResponseEntity.ok(responses.success("ORDER_ALREADY_PAID", "Order already paid.", result));
            default -> ResponseEntity.ok(responses.success("PAYMENT_RETRY_READY", "Checkout ready.", result));
        };
    }

    private void validate(HttpServletRequest request, int limit) throws IOException {
        if (request.getContentLengthLong() > limit) throw new OrderProblem(413, "PAYLOAD_TOO_LARGE");
        int length = request.getInputStream().readNBytes(limit + 1).length;
        if (length > limit) throw new OrderProblem(413, "PAYLOAD_TOO_LARGE");
        if (request.getQueryString() != null || length != 0) {
            throw new OrderProblem(400, "INVALID_REQUEST");
        }
    }
}
