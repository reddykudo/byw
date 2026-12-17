package in.byw.payment.api;

import java.time.Duration;
import jakarta.servlet.http.HttpServletRequest;
import in.byw.payment.application.Deadline;

public final class RequestDeadline implements Deadline {
    private final Deadline deadline;

    public RequestDeadline(Duration duration) {
        deadline = Deadline.after(duration);
    }

    public static RequestDeadline from(HttpServletRequest request) {
        return (RequestDeadline) request.getAttribute(RequestDeadline.class.getName());
    }

    @Override
    public Duration remaining() {
        return deadline.remaining();
    }
}
