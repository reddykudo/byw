package in.byw.order.whatsapp.configuration;

import in.byw.order.privacy.FieldEncryption;
import in.byw.order.whatsapp.adapter.http.MetaWhatsAppSender;
import in.byw.order.whatsapp.adapter.persistence.WhatsAppRepository;
import in.byw.order.whatsapp.application.WhatsAppService;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.Arrays;
import javax.sql.DataSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox & razorpay-test & !production & !prod")
@ConditionalOnProperty(name = "whatsapp.enabled", havingValue = "true")
class WhatsAppConfiguration {
    @Bean
    WhatsAppService whatsAppService(DataSource database, JsonMapper mapper, FieldEncryption encryption,
            Clock clock, MeterRegistry metrics, Environment env,
            @Value("${WHATSAPP_PROCESSING_TIMEOUT:60s}") String processingTimeout,
            @Value("${WHATSAPP_RETRY_DELAYS:1m,5m}") String retryDelays,
            @Value("${WHATSAPP_MAX_ATTEMPTS:3}") int attempts) {
        var timeout = DurationStyle.detectAndParse(processingTimeout);
        var delays = Arrays.stream(retryDelays.split(",")).map(String::trim).map(DurationStyle::detectAndParse).toList();
        if (attempts < 1 || attempts > 3 || delays.size() < attempts - 1) {
            throw new IllegalArgumentException("Invalid WhatsApp attempts or retry delays");
        }
        String expiry = env.getProperty("WHATSAPP_TOKEN_EXPIRES_AT");
        if (expiry != null) {
            var expiresAt = java.time.Instant.parse(expiry);
            io.micrometer.core.instrument.Gauge.builder("order.whatsapp.token.remaining.seconds",
                    () -> java.time.Duration.between(clock.instant(), expiresAt).getSeconds()).register(metrics);
        }
        var sender = new MetaWhatsAppSender(mapper, env.getRequiredProperty("WHATSAPP_GRAPH_VERSION"),
                env.getRequiredProperty("WHATSAPP_PHONE_NUMBER_ID"), env.getRequiredProperty("WHATSAPP_ACCESS_TOKEN"),
                env.getRequiredProperty("WHATSAPP_TEMPLATE"), env.getRequiredProperty("WHATSAPP_LANGUAGE"));
        var logger = LoggerFactory.getLogger(WhatsAppService.class);
        return new WhatsAppService(new WhatsAppRepository(database), sender,
                (orderId, bytes) -> encryption.decrypt(orderId, "phone", bytes),
                clock, timeout, delays.subList(0, attempts - 1), step -> {
                    metrics.counter("order.whatsapp.steps", "step", step).increment();
                    var level = switch (step) {
                        case "UNKNOWN", "FAILED", "leaseExpired", "staleLease" -> logger.atWarn();
                        case "PENDING", "SENT" -> logger.atInfo();
                        default -> logger.atDebug();
                    };
                    level.addKeyValue("layer", "service").addKeyValue("operation", "whatsapp")
                            .addKeyValue("step", step).log("order_step");
                });
    }

    @Bean
    WhatsAppScheduler whatsAppScheduler(WhatsAppService service, MeterRegistry metrics) {
        return new WhatsAppScheduler(service, metrics);
    }

    record WhatsAppScheduler(WhatsAppService service, MeterRegistry metrics) {
        @Scheduled(fixedDelayString = "${WHATSAPP_POLL_INTERVAL:2s}")
        public void poll() {
            try {
                service.runOnce();
            } catch (RuntimeException failure) {
                metrics.counter("order.whatsapp.steps", "step", "workerError").increment();
                LoggerFactory.getLogger(WhatsAppScheduler.class).atError().addKeyValue("layer", "scheduler")
                        .addKeyValue("operation", "whatsapp").addKeyValue("step", "workerError").log("order_step");
            }
        }
    }
}
