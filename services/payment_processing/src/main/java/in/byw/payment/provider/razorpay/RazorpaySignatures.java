package in.byw.payment.provider.razorpay;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox & razorpay-test")
public class RazorpaySignatures implements in.byw.payment.provider.SignatureVerifier {
    private final SecretKeySpec checkout;
    private final SecretKeySpec webhook;

    public RazorpaySignatures(Environment environment) {
        String checkoutSecret = environment.getProperty("RAZORPAY_KEY_SECRET", "");
        String webhookSecret = environment.getProperty("RAZORPAY_WEBHOOK_SECRET", "");
        if (checkoutSecret.isBlank() || checkoutSecret.equals(webhookSecret)) {
            throw new IllegalStateException("Distinct Razorpay secrets required");
        }
        checkout = key(checkoutSecret);
        webhook = webhookSecret.isBlank() ? null : key(webhookSecret);
    }

    public boolean verifyCheckout(String storedProviderOrderId, String providerPaymentId, String signature) {
        if (storedProviderOrderId == null || !storedProviderOrderId.matches("order_[A-Za-z0-9]{1,94}")
                || providerPaymentId == null || !providerPaymentId.matches("pay_[A-Za-z0-9]{1,96}")) {
            return false;
        }
        byte[] message = (storedProviderOrderId + "|" + providerPaymentId).getBytes(StandardCharsets.UTF_8);
        return verify(checkout, message, signature);
    }

    public boolean verifyWebhook(byte[] rawBody, String signature) {
        if (webhook == null) {
            throw new IllegalStateException("Webhook verification is not configured");
        }
        return verify(webhook, rawBody, signature);
    }

    private static SecretKeySpec key(String value) {
        return new SecretKeySpec(value.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    private static boolean verify(SecretKeySpec key, byte[] message, String signature) {
        if (signature == null || !signature.matches("[a-fA-F0-9]{64}")) {
            return false;
        }
        try {
            Mac mac = Mac.getInstance(key.getAlgorithm());
            mac.init(key);
            return MessageDigest.isEqual(mac.doFinal(message), HexFormat.of().parseHex(signature));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Signature verification unavailable");
        }
    }
}
