package in.byw.contributor.eligibility.configuration;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.eligibility.application.EligibilityLookup;
import in.byw.contributor.eligibility.application.PaymentEligibilityService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
public class EligibilityConfiguration {
    @Bean
    public PaymentEligibilityService paymentEligibilityService(EligibilityLookup repository, ContributorEvents events,
                                                               Environment environment) {
        if (environment.matchesProfiles("prod", "production")
                || !environment.getProperty("RAZORPAY_KEY_ID", "").isEmpty()
                || !environment.getProperty("RAZORPAY_KEY_SECRET", "").isEmpty()) {
            throw new IllegalStateException("Sandbox requires an isolated Contributor service");
        }
        return new PaymentEligibilityService(repository, events);
    }
}
