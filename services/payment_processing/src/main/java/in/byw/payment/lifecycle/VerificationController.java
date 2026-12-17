package in.byw.payment.lifecycle;

import in.byw.payment.api.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox & razorpay-test")
class VerificationController {
    private final RecoveryService recovery;
    private final ApiResponses responses;
    private final JsonMapper mapper;
    private final Clock clock;
    private final Map<UUID, Queue<Instant>> calls = new HashMap<>();

    VerificationController(RecoveryService recovery, ApiResponses responses, JsonMapper mapper, Clock clock) {
        this.recovery = recovery;
        this.responses = responses;
        this.mapper = mapper;
        this.clock = clock;
    }

    private synchronized void limit(UUID orderId) {
        Instant now = clock.instant();
        if (calls.size() >= 10000) {
            calls.values().removeIf(times -> times.stream().noneMatch(time -> time.isAfter(now.minusSeconds(60))));
            if (!calls.containsKey(orderId) && calls.size() >= 10000) throw new RateLimitExceeded(Duration.ofMinutes(1));
        }
        var times = calls.computeIfAbsent(orderId, ignored -> new ArrayDeque<>());
        while (!times.isEmpty() && !times.element().isAfter(now.minusSeconds(60))) times.remove();
        if (times.size() >= 5) throw new RateLimitExceeded(Duration.between(now, times.element().plusSeconds(60)));
        times.add(now);
    }

    @PostMapping(path="/api/v1/payments/verify", consumes="application/json")
    ResponseEntity<?> verify(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        byte[] raw = request.getInputStream().readNBytes(4097);
        if (raw.length > 4096) throw new ResponseStatusException(HttpStatus.valueOf(413));
        RecoveryService.Callback body;
        try {
            body = mapper.readValue(raw, RecoveryService.Callback.class);
        } catch (JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (body == null || body.orderId() == null || body.providerOrderId() == null
                || body.providerPaymentId() == null || body.providerSignature() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        limit(body.orderId());
        boolean verified = recovery.verify(body, (String) request.getAttribute("X-Request-ID"));
        var data = Map.of("orderId", body.orderId(), "paymentStatus", verified ? "SUCCESSFUL" : "PAYMENT_IN_PROGRESS");
        return verified ? ResponseEntity.ok(responses.success("PAYMENT_VERIFIED", "Payment verified.", data))
                : ResponseEntity.accepted().body(responses.success("PAYMENT_VERIFICATION_PENDING", "Verification pending.", data));
    }
}
