package in.byw.payment.summary;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class SummaryConfiguration {
    @Bean
    FinancialSummaryService financialSummaryService(FinancialLedger ledger) {
        return new FinancialSummaryService(ledger);
    }
}
