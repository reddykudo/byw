package in.byw.payment.creation;

import java.util.UUID;
import in.byw.payment.api.ApiResponse;
import in.byw.payment.api.ApiResponses;
import in.byw.payment.api.RequestDeadline;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox & razorpay-test")
class PaymentCreationController {
    private final PaymentCreationService service;
    private final ApiResponses responses;

    PaymentCreationController(PaymentCreationService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @PostMapping(path = "/internal/v1/payments/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<PaymentCreationService.Result>> create(
            @RequestBody PaymentOrderRequest body, @RequestHeader("Idempotency-Key") UUID key,
            HttpServletRequest request) {
        if (request.getQueryString() != null || java.util.Collections.list(request.getHeaders("Idempotency-Key")).size() != 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var result = service.create(body, key, (String) request.getAttribute("X-Request-ID"), RequestDeadline.from(request));
        org.slf4j.LoggerFactory.getLogger(PaymentCreationController.class).atInfo()
                .addKeyValue("status", result.status()).addKeyValue("checkoutAvailable", result.checkout() != null)
                .log("payment_order_reserved");
        if (result.status().equals("UNKNOWN")) {
            return ResponseEntity.accepted().body(responses.success("PAYMENT_ORDER_PROCESSING", "Payment processing.", result));
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(responses.success("PAYMENT_ORDER_CREATED", "Payment order created.", result));
    }
}
