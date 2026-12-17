package in.byw.payment.provider;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import in.byw.payment.api.RequestDeadline;

public interface PaymentProvider {
    record OrderRequest(UUID orderId, long amountInPaise, String currency) {
        public OrderRequest {
            if (orderId == null || orderId.version() != 4 || orderId.variant() != 2
                    || amountInPaise <= 0 || !"INR".equals(currency)) {
                throw new IllegalArgumentException("Invalid payment order");
            }
        }
    }

    record ProviderOrder(String providerOrderId, UUID receipt, long amountInPaise, String currency) {
        public ProviderOrder {
            if (providerOrderId == null || providerOrderId.isBlank() || receipt == null
                    || amountInPaise <= 0 || !"INR".equals(currency)) {
                throw new IllegalArgumentException("Invalid provider order");
            }
        }

        public boolean matches(OrderRequest request) {
            return receipt.equals(request.orderId()) && amountInPaise == request.amountInPaise()
                    && currency.equals(request.currency());
        }
    }

    enum PaymentStatus { PENDING, AUTHORIZED, FAILED, CAPTURED }

    record GatewayCharges(Long feeInMinorUnits, Long taxInMinorUnits) {
        public static final GatewayCharges UNKNOWN = new GatewayCharges(null, null);

        public GatewayCharges {
            if ((feeInMinorUnits != null && feeInMinorUnits < 0) || (taxInMinorUnits != null && taxInMinorUnits < 0)) {
                throw new IllegalArgumentException("Actual charge totals must be nonnegative");
            }
        }

        public boolean known() {
            return feeInMinorUnits != null || taxInMinorUnits != null;
        }
    }

    record PaymentEvidence(String providerPaymentId, String providerOrderId, long amountInMinorUnits,
                           String currency, PaymentStatus status, Instant capturedAt, Instant failedAt,
                           GatewayCharges charges) {
        public PaymentEvidence(String providerPaymentId, String providerOrderId, long amountInMinorUnits,
                               String currency, PaymentStatus status, Instant capturedAt, Instant failedAt) {
            this(providerPaymentId, providerOrderId, amountInMinorUnits, currency, status, capturedAt, failedAt,
                    GatewayCharges.UNKNOWN);
        }

        public PaymentEvidence(String providerPaymentId, String providerOrderId, long amountInMinorUnits,
                               String currency, PaymentStatus status, Instant capturedAt) {
            this(providerPaymentId, providerOrderId, amountInMinorUnits, currency, status, capturedAt, null);
        }

        public PaymentEvidence {
            if (providerPaymentId == null || providerPaymentId.isBlank()
                    || providerOrderId == null || providerOrderId.isBlank()
                    || amountInMinorUnits <= 0 || currency == null || !currency.matches("[A-Z]{3}")
                    || charges == null || (charges.known() && status != PaymentStatus.CAPTURED)
                    || status == null || (failedAt != null && status != PaymentStatus.FAILED)
                    || (capturedAt != null && status != PaymentStatus.CAPTURED)) {
                throw new IllegalArgumentException("Invalid payment evidence");
            }
        }
    }

    // A create failure without proof of noncreation is always ambiguous.
    final class CreationUnknown extends RuntimeException {}
    final class EvidenceUnavailable extends RuntimeException {}

    ProviderOrder createOrder(OrderRequest request, RequestDeadline deadline);
    ProviderOrder fetchOrder(String providerOrderId, RequestDeadline deadline);
    PaymentEvidence fetchPayment(String providerPaymentId, RequestDeadline deadline);
    List<PaymentEvidence> listOrderPayments(String providerOrderId, RequestDeadline deadline);
}
