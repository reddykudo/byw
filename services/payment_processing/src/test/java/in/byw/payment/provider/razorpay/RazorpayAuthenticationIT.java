package in.byw.payment.provider.razorpay;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

// Explicit test-mode authentication only. No order creation, response persistence or redirects.
@EnabledIfSystemProperty(named = "razorpay.test.auth", matches = "true")
class RazorpayAuthenticationIT {
    @Test
    void authenticatesReadOnlyWithTestCredentials() {
        new ApplicationContextRunner()
                .withPropertyValues("spring.profiles.active=sandbox,razorpay-test")
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .run(context -> {
                    var environment = context.getEnvironment();
                    String keyId = environment.getRequiredProperty("RAZORPAY_KEY_ID");
                    String secret = environment.getRequiredProperty("RAZORPAY_KEY_SECRET");
                    assertTrue(keyId.matches("rzp_test_[A-Za-z0-9]+") && !secret.isBlank());
                    String basic = Base64.getEncoder().encodeToString((keyId + ":" + secret).getBytes(StandardCharsets.UTF_8));
                    var request = HttpRequest.newBuilder(URI.create("https://api.razorpay.com/v1/orders?count=1"))
                            .header("Authorization", "Basic " + basic)
                            .timeout(Duration.ofSeconds(10)).GET().build();
                    try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                            .followRedirects(HttpClient.Redirect.NEVER).build()) {
                        var response = client.send(request, HttpResponse.BodyHandlers.discarding());
                        assertEquals(200, response.statusCode(), "Razorpay Test Mode authentication");
                    } catch (IOException unavailable) {
                        fail("Unable to connect to Razorpay Test Mode");
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        fail("Test Mode authentication interrupted");
                    }
                });
    }
}
