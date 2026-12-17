package in.byw.order.api;

import in.byw.order.application.Deadline;
import java.time.Duration;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class RequestDeadline implements Deadline {
    private final long end;

    public RequestDeadline(Duration duration) {
        end = System.nanoTime() + duration.toNanos();
    }

    public static RequestDeadline from(HttpServletRequest request) {
        return (RequestDeadline) request.getAttribute(RequestDeadline.class.getName());
    }

    public Duration remaining() {
        long remaining = end - System.nanoTime();
        if (remaining <= 0) {
            throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT);
        }
        return Duration.ofNanos(remaining);
    }
}
