package in.byw.order.creation.domain;

import java.util.UUID;

public record CreateOrderRequest(String username, UUID appreciationItemId, Pricing confirmedPricing,
                                 Appreciator appreciator, Consent consent) {
    public CreateOrderRequest {
        if (username == null || !username.matches("[a-z0-9]{7,20}") || appreciationItemId == null
                || appreciationItemId.version() != 4 || appreciationItemId.variant() != 2 || confirmedPricing == null) {
            throw new IllegalArgumentException("Invalid order request");
        }
        if (consent == null) {
            consent = new Consent(false, false);
        }
        if (consent.whatsappConsent() && (appreciator == null || appreciator.phone() == null)) {
            throw new IllegalArgumentException("WhatsApp consent requires a phone number");
        }
    }

    public record Pricing(long priceInPaise, long estimatedGatewayFeeInPaise, long estimatedGatewayTaxInPaise,
                          long totalPayableInPaise, String currency) {
        public Pricing {
            if (priceInPaise <= 0 || priceInPaise % 100 != 0 || estimatedGatewayFeeInPaise < 0
                    || estimatedGatewayTaxInPaise < 0 || !"INR".equals(currency)
                    || totalPayableInPaise != Math.addExact(priceInPaise,
                        Math.addExact(estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise))) {
                throw new IllegalArgumentException("Invalid confirmed pricing");
            }
        }
    }

    public record Consent(Boolean sharingConsent, Boolean whatsappConsent) {
        public Consent {
            sharingConsent = Boolean.TRUE.equals(sharingConsent);
            whatsappConsent = Boolean.TRUE.equals(whatsappConsent);
        }
    }

    public record Appreciator(String name, String phone, String message) {
        public Appreciator {
            name = normalize(name, 50);
            phone = normalize(phone, 13);
            message = normalize(message, 250);
            if (phone != null && !phone.matches("[+]91[6-9][0-9]{9}")) {
                throw new IllegalArgumentException("Invalid phone number");
            }
        }

        private static String normalize(String value, int limit) {
            if (value == null || value.isBlank()) {
                return null;
            }
            String text = value.strip();
            if (text.codePointCount(0, text.length()) > limit || text.indexOf(0) >= 0
                    || !java.nio.charset.StandardCharsets.UTF_8.newEncoder().canEncode(text)) {
                throw new IllegalArgumentException("Invalid appreciator detail");
            }
            return text;
        }

        @Override
        public String toString() {
            return "Appreciator[redacted]";
        }
    }

    @Override
    public String toString() {
        return "CreateOrderRequest[redacted]";
    }
}
