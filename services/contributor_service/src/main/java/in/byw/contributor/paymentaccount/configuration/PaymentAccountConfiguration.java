package in.byw.contributor.paymentaccount.configuration;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import in.byw.contributor.paymentaccount.application.PaymentAccounts;
import in.byw.contributor.privacy.FieldEncryption;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class PaymentAccountConfiguration {
    @Bean
    PaymentAccountService paymentAccountService(PaymentAccounts accounts, ContributorTransactions transactions,
            FieldEncryption encryption, Clock clock, ContributorEvents events,
            @Value("${CONTRIBUTOR_ACCOUNT_MIN_DIGITS:9}") int minDigits,
            @Value("${CONTRIBUTOR_ACCOUNT_MAX_DIGITS:18}") int maxDigits) {
        return new PaymentAccountService(accounts, transactions, encryption::encrypt, clock, events, minDigits, maxDigits);
    }
}
