package in.byw.payment.creation;

import in.byw.payment.provider.PaymentProvider;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox & razorpay-test")
class CreationConfiguration {
    @Bean
    PaymentCreationService paymentCreationService(PaymentReservation reservation, PaymentProvider provider,
            Clock clock, @Value("${RAZORPAY_KEY_ID}") String keyId) {
        return new PaymentCreationService(reservation, provider, clock, keyId);
    }
}
