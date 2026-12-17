package in.byw.contributor.profile.configuration;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.profile.application.ContributorProfileService;
import in.byw.contributor.profile.application.ContributorProfiles;
import in.byw.contributor.profile.application.ProfileImages;
import in.byw.contributor.profile.application.PublicProfileService;
import in.byw.contributor.profile.application.PublicProfiles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class ProfileConfiguration {
    @Bean
    PublicProfileService publicProfileService(PublicProfiles profiles, ContributorEvents events) {
        return new PublicProfileService(profiles, events);
    }

    @Bean
    ContributorProfileService contributorProfileService(ContributorProfiles profiles, ContributorEvents events,
            ProfileImages images, ContributorTransactions transactions) {
        return new ContributorProfileService(profiles, events, images, transactions);
    }
}
