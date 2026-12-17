package in.byw.payment.application;

import java.time.Duration;

public interface Deadline {
    Duration remaining();

    static Deadline after(Duration duration) {
        long end = System.nanoTime() + duration.toNanos();
        return () -> {
            long remaining = end - System.nanoTime();
            if (remaining <= 0) {
                throw new PaymentFailure(PaymentFailure.Reason.DEADLINE_EXCEEDED);
            }
            return Duration.ofNanos(remaining);
        };
    }
}
