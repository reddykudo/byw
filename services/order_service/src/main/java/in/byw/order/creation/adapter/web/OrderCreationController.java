package in.byw.order.creation.adapter.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import in.byw.order.api.RequestDeadline;
import in.byw.order.creation.application.OrderCreationService;
import in.byw.order.creation.domain.CreateOrderRequest;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox & razorpay-test")
class OrderCreationController {
    private static final Logger logger = LoggerFactory.getLogger(OrderCreationController.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "createOrder")
                .addKeyValue("step", step).log("order_step");
    }

    private final OrderCreationService orders;
    private final ApiResponses responses;
    private final JsonMapper mapper;

    OrderCreationController(OrderCreationService orders, ApiResponses responses, JsonMapper mapper) {
        this.orders = orders;
        this.responses = responses;
        this.mapper = mapper;
    }

    @PostMapping(path = "/api/v1/orders", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<ApiResponse<?>> create(@RequestHeader("Idempotency-Key") UUID key,
                                          HttpServletRequest request) throws IOException {
        step("validateHeaders");
        var deadline = new RequestDeadline(Duration.ofSeconds(30));
        if (request.getQueryString() != null || Collections.list(request.getHeaders("Idempotency-Key")).size() != 1) {
            step("rejectInput");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        step("readBody");
        byte[] body = request.getInputStream().readNBytes(4097);
        if (body.length > 4096) {
            step("rejectInput");
            throw new ResponseStatusException(HttpStatus.valueOf(413));
        }
        try {
            step("validateRequest");
            var order = mapper.readValue(body, CreateOrderRequest.class);
            if (order == null) {
                step("rejectInput");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            step("invokeService");
            var result = orders.create(key, order, (String) request.getAttribute("X-Request-ID"), deadline);
            if (result.processing()) {
                step("processing");
                return ResponseEntity.accepted().body(responses.success("ORDER_PROCESSING", "Order processing.", result.order()));
            }
            step("created");
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(responses.success("ORDER_CREATED", "Order created.", result.order()));
        } catch (JacksonException invalid) {
            step("rejectInput");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        } catch (OrderCreationService.Duplicate duplicate) {
            step("duplicate");
            var reservation = duplicate.reservation();
            Map<String, Object> metadata = reservation.orderId() == null ? Map.of("status", reservation.status())
                    : Map.of("orderId", reservation.orderId(), "status", reservation.status());
            step("conflict");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(responses.failure(
                    "IDEMPOTENCY_KEY_ALREADY_USED", "Idempotency key already used.", metadata));
        } catch (OrderCreationService.Changed changed) {
            step("conflict");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(responses.failure(
                    "PRICE_CHANGED", "Review the new price.", Map.of("preview", changed.preview())));
        }
    }
}
