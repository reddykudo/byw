package in.byw.payment.pricing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PricingConfiguration {
    @Bean
    FeeCalculator feeCalculator(@Value("${GATEWAY_FEE_BPS:-1}") int fee,
                                @Value("${GATEWAY_TAX_BPS:-1}") int tax) {
        return new FeeCalculator(fee, tax);
    }
}
