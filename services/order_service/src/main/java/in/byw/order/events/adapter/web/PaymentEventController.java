package in.byw.order.events.adapter.web;

import in.byw.order.api.*;
import in.byw.order.events.application.PaymentEventService;
import in.byw.order.events.domain.PaymentEvent;
import in.byw.order.lifecycle.application.OrderProblem;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("sandbox & razorpay-test")
class PaymentEventController {
    private final PaymentEventCodec codec;
    private final PaymentEventService service;
    private final ApiResponses responses;

    PaymentEventController(PaymentEventCodec codec, PaymentEventService service, ApiResponses responses) {
        this.codec = codec;
        this.service = service;
        this.responses = responses;
    }

    @PostMapping(path = "/internal/v1/orders/payment-events", consumes = "application/json")
    ApiResponse<?> receive(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getHeader("Idempotency-Key") != null) {
            throw new OrderProblem(400, "INVALID_REQUEST");
        }
        byte[] body = request.getInputStream().readNBytes(4097);
        if (body.length > 4096) throw new OrderProblem(413, "PAYLOAD_TOO_LARGE");
        PaymentEvent event;
        try {
            event = codec.decode(body);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new OrderProblem(400, "INVALID_REQUEST");
        }
        var result = service.process(event, codec.fingerprint(event), (String) request.getAttribute("X-Request-ID"),
                RequestDeadline.from(request));
        String code = result.duplicate() ? "PAYMENT_EVENT_ALREADY_PROCESSED" : "PAYMENT_EVENT_PROCESSED";
        return responses.success(code, "Payment event acknowledged.", result);
    }
}
