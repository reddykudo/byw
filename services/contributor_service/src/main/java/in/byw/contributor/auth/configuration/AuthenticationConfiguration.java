package in.byw.contributor.auth.configuration;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.auth.application.ContributorAuthenticationService;
import in.byw.contributor.auth.application.ContributorCredentials;
import in.byw.contributor.auth.application.ContributorSessionService;
import in.byw.contributor.auth.application.PasswordHashing;
import in.byw.contributor.auth.application.SessionAccess;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class AuthenticationConfiguration {
    @Bean
    ContributorAuthenticationService contributorAuthenticationService(ContributorCredentials credentials,
            ContributorEvents events, Clock clock, ContributorTransactions transactions, PasswordHashing encoder) {
        return new ContributorAuthenticationService(credentials, events, clock, transactions, encoder);
    }

    @Bean
    ContributorSessionService contributorSessionService(SessionAccess access, Clock clock,
                                                         ContributorEvents events) {
        return new ContributorSessionService(access, clock, events);
    }
}
