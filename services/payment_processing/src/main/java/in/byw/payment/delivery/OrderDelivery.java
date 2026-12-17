package in.byw.payment.delivery;

import java.sql.SQLException;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox & razorpay-test")
public class OrderDelivery {
    private final OutboxRepository repository;
    private final OrderEventClient client;

    OrderDelivery(OutboxRepository repository, OrderEventClient client) {
        this.repository = repository;
        this.client = client;
    }

    @Scheduled(initialDelayString="${PAYMENT_WORKER_START_DELAY:0s}", fixedDelayString="${PAYMENT_OUTBOX_INTERVAL:5s}")
    public void deliver() throws SQLException, InterruptedException {
        if (!client.configured()) return;
        var event = repository.claim();
        if (event == null) return;
        var response = client.send(event);
        if (response.acknowledged()) {
            repository.finish(event, "DELIVERED", null, 0);
            LoggerFactory.getLogger(getClass()).atInfo().addKeyValue("eventId", event.id())
                    .addKeyValue("attempt", event.attempts()).log("payment_event_delivered");
            return;
        }
        int code = response.status();
        boolean retry = event.attempts() < 10 && (code == 0 || code == 200 || code == 429 || code >= 500);
        int delay = ThreadLocalRandom.current().nextInt(30, Math.min(900, 30 << (event.attempts()-1))+1);
        repository.finish(event, retry ? "PENDING" : "FAILED", "ORDER_RESPONSE_" + code, delay);
        LoggerFactory.getLogger(getClass()).atWarn().addKeyValue("eventId",event.id())
                .addKeyValue("retry",retry).addKeyValue("httpStatus",code).log("Order acknowledgement unavailable");
    }
}
