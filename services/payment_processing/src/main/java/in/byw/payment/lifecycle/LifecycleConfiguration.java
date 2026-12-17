package in.byw.payment.lifecycle;

import in.byw.payment.provider.PaymentProvider;
import java.time.Clock;
import in.byw.payment.provider.SignatureVerifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("sandbox & razorpay-test")
class LifecycleConfiguration {
    @Bean
    RecoveryService recoveryService(PaymentOrders orders, RecoveryStore recovery, PaymentProvider provider,
                                    SignatureVerifier signatures) {
        return new RecoveryService(orders, recovery, provider, signatures);
    }

    @Bean
    PaymentService paymentService(PaymentOrders orders, Clock clock, PaymentProvider provider,
            @Value("${RAZORPAY_KEY_ID}") String key, @Value("${PAYMENT_SANDBOX_REUSE:false}") boolean reuse) {
        return new PaymentService(orders, clock, key, reuse, provider);
    }
}
