package in.byw.order.creation.configuration;

import in.byw.order.catalogue.application.PricePreviewService;
import in.byw.order.creation.application.CreationEvents;
import in.byw.order.creation.application.FinalizationStore;
import in.byw.order.creation.application.OrderCreationService;
import in.byw.order.creation.application.OrderGateway;
import in.byw.order.creation.application.OrderPreparation;
import in.byw.order.creation.application.OrderStore;
import in.byw.order.privacy.FieldEncryption;
import java.time.Clock;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class CreationConfiguration {
    @Bean
    OrderPreparation orderPreparation(Clock clock, FieldEncryption encryption) {
        return new OrderPreparation(clock, encryption::encrypt);
    }

    @Bean
    @Profile("razorpay-test")
    OrderCreationService orderCreationService(OrderStore orders, FinalizationStore finalization,
                                              OrderGateway clients, PricePreviewService previews,
                                              OrderPreparation preparation) {
        var logger = LoggerFactory.getLogger(OrderCreationService.class);
        CreationEvents events = step -> {
            var event = switch (step) {
                case ACCOUNT_UNAVAILABLE, DUPLICATE, PRICE_CHANGED, ORDER_COMMITTED, PROCESSING, COMPLETED, REJECT_RESERVATION -> logger.atInfo();
                default -> logger.atDebug();
            };
            event.addKeyValue("layer", "service").addKeyValue("operation", "createOrder")
                    .addKeyValue("step", step.name()).log("order_step");
        };
        return new OrderCreationService(orders, finalization, clients, previews, preparation, events);
    }
}
