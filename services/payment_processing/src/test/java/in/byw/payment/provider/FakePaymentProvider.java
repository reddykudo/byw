package in.byw.payment.provider;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import in.byw.payment.api.RequestDeadline;

final class FakePaymentProvider implements PaymentProvider {
    private final Map<String, ProviderOrder> orders = new LinkedHashMap<>();
    private final Map<String, PaymentEvidence> evidence = new LinkedHashMap<>();
    private boolean loseResponse;

    synchronized void loseNextCreationResponse() {
        loseResponse = true;
    }

    synchronized void recordEvidence(PaymentEvidence payment) {
        if (!orders.containsKey(payment.providerOrderId())) {
            throw new IllegalArgumentException("Unknown fixture order");
        }
        evidence.put(payment.providerPaymentId(), payment);
    }

    synchronized int orderCount() {
        return orders.size();
    }

    @Override
    public synchronized ProviderOrder createOrder(OrderRequest request, RequestDeadline deadline) {
        deadline.remaining();
        String id = "order_fixture" + (orders.size() + 1);
        var order = new ProviderOrder(id, request.orderId(), request.amountInPaise(), request.currency());
        orders.put(id, order);
        if (loseResponse) {
            loseResponse = false;
            throw new CreationUnknown();
        }
        return order;
    }

    @Override
    public synchronized ProviderOrder fetchOrder(String providerOrderId, RequestDeadline deadline) {
        deadline.remaining();
        var order = orders.get(providerOrderId);
        if (order == null) {
            throw new EvidenceUnavailable();
        }
        return order;
    }

    @Override
    public synchronized PaymentEvidence fetchPayment(String providerPaymentId, RequestDeadline deadline) {
        deadline.remaining();
        var payment = evidence.get(providerPaymentId);
        if (payment == null) {
            throw new EvidenceUnavailable();
        }
        return payment;
    }

    @Override
    public synchronized List<PaymentEvidence> listOrderPayments(String providerOrderId, RequestDeadline deadline) {
        fetchOrder(providerOrderId, deadline);
        return evidence.values().stream().filter(payment -> providerOrderId.equals(payment.providerOrderId())).toList();
    }
}
