package in.byw.order.catalogue.configuration;

import in.byw.order.catalogue.application.PricingService;
import in.byw.order.catalogue.application.CatalogueEvents;
import in.byw.order.catalogue.application.CatalogueItems;
import in.byw.order.catalogue.application.CatalogueService;
import in.byw.order.catalogue.application.PaymentFees;
import in.byw.order.catalogue.application.PricePreviewService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class CatalogueConfiguration {
    private static final Logger logger = LoggerFactory.getLogger(CatalogueEvents.class);

    @Bean
    PricingService pricingService(PricingService.Store store) {
        return new PricingService(store);
    }

    @Bean
    CatalogueEvents catalogueEvents() {
        return step -> {
            String operation = switch (step) {
                case READ_ACTIVE_ITEMS, CHECK_ITEM_LIMIT, LIMIT_EXCEEDED, CATALOGUE_READY -> "catalogue";
                default -> "pricePreview";
            };
            var event = switch (step) {
                case LIMIT_EXCEEDED, ESTIMATE_REJECTED -> logger.atError();
                case CATALOGUE_READY, PREVIEW_READY, ITEM_UNAVAILABLE -> logger.atInfo();
                default -> logger.atDebug();
            };
            event.addKeyValue("layer", "service").addKeyValue("operation", operation)
                    .addKeyValue("step", step.name()).log("order_step");
        };
    }

    @Bean
    CatalogueService catalogueService(CatalogueItems items, CatalogueEvents events) {
        return new CatalogueService(items, events);
    }

    @Bean
    PricePreviewService pricePreviewService(CatalogueItems items, PaymentFees payment, CatalogueEvents events) {
        return new PricePreviewService(items, payment, events);
    }
}
