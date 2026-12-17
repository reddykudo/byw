package in.byw.order.lifecycle.configuration;

import in.byw.order.creation.application.OrderGateway;
import in.byw.order.events.application.PaymentEventService;
import in.byw.order.lifecycle.application.*;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("sandbox & razorpay-test")
class LifecycleConfiguration {
    @Bean
    LifecycleLog lifecycleLog(MeterRegistry metrics) {
        var logger = LoggerFactory.getLogger("in.byw.order.lifecycle");
        return (operation, step) -> {
            metrics.counter("order.lifecycle.steps", "operation", operation, "step", step).increment();
            var level = switch (step) {
                case "lateCapture", "critical", "high" -> logger.atError();
                case "awaitingCaptureEvent", "warning", "uncertain", "deferred" -> logger.atWarn();
                case "committed", "duplicate", "authorizeOnce", "finalize", "checked" -> logger.atInfo();
                default -> logger.atDebug();
            };
            level.addKeyValue("operation", operation).addKeyValue("step", step)
                    .addKeyValue("layer", "service").log("order_step");
        };
    }

    @Bean
    OrderStatusService orderStatus(LifecycleStore store, PaymentGateway payments, OrderGateway contributors,
                                   Clock clock, LifecycleLog log) {
        return new OrderStatusService(store, payments, contributors, clock, log);
    }

    @Bean
    RetryService retries(LifecycleStore store, PaymentGateway payments, OrderStatusService status,
                         Clock clock, LifecycleLog log) {
        return new RetryService(store, payments, status, clock, log);
    }

    @Bean
    PaymentEventService paymentEvents(LifecycleStore store, PaymentGateway payments, Clock clock, LifecycleLog log) {
        return new PaymentEventService(store, payments, clock, log);
    }

    @Bean
    RecoveryService recovery(LifecycleStore store, PaymentGateway payments, RetryService retries,
                             Clock clock, LifecycleLog log) {
        return new RecoveryService(store, payments, retries, clock, log);
    }
}
