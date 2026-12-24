package in.byw.contributor.operator.configuration;

import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.auth.application.PasswordHashing;
import in.byw.contributor.operator.application.ContributorManagementService;
import in.byw.contributor.operator.application.OperatorStore;
import in.byw.contributor.privacy.ContactLookup;
import in.byw.contributor.privacy.FieldEncryption;
import in.byw.contributor.profile.application.ProfileImages;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox")
class OperatorConfiguration {
    @Bean
    ContributorManagementService contributorManagementService(OperatorStore store, ContributorTransactions transactions,
            FieldEncryption encryption, ContactLookup lookup, PasswordHashing passwords, ProfileImages images) {
        var protection = new ContributorManagementService.ContactProtection() {
            public byte[] encrypt(UUID id, String purpose, String value) {
                return encryption.encrypt(id, purpose, value);
            }

            public byte[] email(String value) { return lookup.email(value); }
            public byte[] phone(String value) { return lookup.phone(value); }
        };
        return new ContributorManagementService(store, transactions, protection, passwords, images);
    }
}
