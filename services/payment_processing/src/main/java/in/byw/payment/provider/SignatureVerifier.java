package in.byw.payment.provider;

public interface SignatureVerifier {
    boolean verifyCheckout(String storedProviderOrderId, String providerPaymentId, String signature);
    boolean verifyWebhook(byte[] rawBody, String signature);
}
