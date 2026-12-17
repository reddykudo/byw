package in.byw.contributor.history.configuration;

import in.byw.contributor.history.application.ContributorHistoryService;
import in.byw.contributor.history.application.OrderHistory;
import in.byw.contributor.history.application.PaymentHistory;
import java.time.Clock;
import in.byw.contributor.application.ContributorEvents;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class HistoryConfiguration {
    @Bean
    ContributorHistoryService contributorHistoryService(OrderHistory orders, PaymentHistory payments,
                                                        Clock clock, ContributorEvents events) {
        return new ContributorHistoryService(orders, payments, clock, events);
    }
}
