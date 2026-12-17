package in.byw.order.history.configuration;

import in.byw.order.history.application.HistoryReader;
import in.byw.order.history.application.HistoryService;
import in.byw.order.privacy.FieldEncryption;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class HistoryConfiguration {
    @Bean
    HistoryService historyService(HistoryReader reader, FieldEncryption encryption, MeterRegistry metrics) {
        var logger = LoggerFactory.getLogger(HistoryService.class);
        return new HistoryService(reader, encryption::decrypt, step -> {
            metrics.counter("order.history.steps", "step", step.name()).increment();
            var log = switch (step) {
                case PAGE_READY, DETAIL_READY -> logger.atInfo();
                default -> logger.atDebug();
            };
            log.addKeyValue("layer", "service").addKeyValue("operation", "history")
                    .addKeyValue("step", step.name()).log("order_step");
        });
    }
}
