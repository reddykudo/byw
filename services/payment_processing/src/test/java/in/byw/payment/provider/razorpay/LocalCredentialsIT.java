package in.byw.payment.provider.razorpay;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.Properties;

import in.byw.payment.api.RequestDeadline;
import in.byw.payment.provider.PaymentProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// Explicit local check. Never connects to Razorpay or prints credentials, even on failure.
class LocalCredentialsIT {
    @Test
    void privateFileSuppliesOnlyTheSandboxAdapter() throws Exception {
        Properties credentials = new Properties();
        try (var stream = Files.newInputStream(Path.of(".env.razorpay-test.properties"))) {
            credentials.load(stream);
        }
        String expected = credentials.getProperty("RAZORPAY_KEY_ID") + ":" + credentials.getProperty("RAZORPAY_KEY_SECRET");
        var runner = new ApplicationContextRunner().withInitializer(new ConfigDataApplicationContextInitializer());
        runner.withPropertyValues("spring.profiles.active=sandbox,razorpay-test").run(context -> {
            HttpClient http = mock(HttpClient.class);
            when(http.send(any(), any())).thenAnswer(call -> {
                HttpRequest request = call.getArgument(0);
                String authorization = request.headers().firstValue("Authorization").orElseThrow();
                assertTrue(authorization.startsWith("Basic "));
                byte[] decoded = Base64.getDecoder().decode(authorization.substring(6));
                assertTrue(MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), decoded));
                throw new IOException("Simulated offline response");
            });
            var adapter = new RazorpayTestAdapter(context.getEnvironment(), JsonMapper.builder().build(), http);
            assertThrows(PaymentProvider.EvidenceUnavailable.class,
                    () -> adapter.fetchOrder("order_fixture", new RequestDeadline(Duration.ofSeconds(5))));
            verify(http).send(any(), any());
        });
        for (String profile : new String[]{"sandbox", "razorpay-test", "default"}) {
            runner.withPropertyValues("spring.profiles.active=" + profile).run(context ->
                    assertFalse(context.getEnvironment().containsProperty("RAZORPAY_KEY_SECRET")));
        }
    }
}
