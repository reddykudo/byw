package in.byw.payment.webhook;

import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox & razorpay-test")
class WebhookController {
    private static final int BODY_LIMIT = 256 * 1024;
    private final WebhookReceiver receiver;

    WebhookController(WebhookReceiver receiver) {
        this.receiver = receiver;
    }

    @PostMapping("/api/v1/webhooks/razorpay")
    void receive(HttpServletRequest request) throws IOException {
        String signature = singleHeader(request, "X-Razorpay-Signature");
        String eventId = singleHeader(request, "X-Razorpay-Event-Id");
        if (signature == null || request.getQueryString() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        byte[] raw = request.getInputStream().readNBytes(BODY_LIMIT + 1);
        if (raw.length > BODY_LIMIT) {
            throw new ResponseStatusException(HttpStatus.valueOf(413));
        }
        receiver.receive(raw, signature, eventId, (String) request.getAttribute("X-Request-ID"));
    }

    private String singleHeader(HttpServletRequest request, String name) {
        var values = request.getHeaders(name);
        String value = values.hasMoreElements() ? values.nextElement() : null;
        if (values.hasMoreElements()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return value;
    }
}
