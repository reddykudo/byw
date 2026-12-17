package in.byw.order.catalogue.application;

import in.byw.order.application.Deadline;
import in.byw.order.catalogue.application.CatalogueEvents.Step;
import in.byw.order.catalogue.domain.AppreciationItem;
import java.util.UUID;

public class PricePreviewService {
    private final CatalogueItems items;
    private final PaymentFees payment;
    private final CatalogueEvents events;

    public PricePreviewService(CatalogueItems items, PaymentFees payment, CatalogueEvents events) {
        this.items = items;
        this.payment = payment;
        this.events = events;
    }

    public record Preview(UUID appreciationItemId, String name, String icon, long priceInPaise,
                          long estimatedGatewayFeeInPaise, long estimatedGatewayTaxInPaise,
                          long totalPayableInPaise, String currency) {}

    public Preview preview(UUID itemId, String requestId, Deadline deadline) {
        deadline.remaining();
        events.record(Step.LOAD_PREVIEW_ITEM);
        AppreciationItem item = items.findActive(itemId).orElseThrow(() -> {
            events.record(Step.ITEM_UNAVAILABLE);
            return new CatalogueFailure.ItemUnavailable();
        });

        // The item read must finish before contacting Payment.
        events.record(Step.REQUEST_FEE);
        PaymentFees.Estimate estimate = payment.estimate(item.priceInPaise(), requestId, deadline);
        deadline.remaining();
        events.record(Step.VERIFY_ESTIMATE);
        if (!matches(item.priceInPaise(), estimate)) {
            events.record(Step.ESTIMATE_REJECTED);
            throw new CatalogueFailure.InvalidEstimate();
        }
        events.record(Step.PREVIEW_READY);
        return new Preview(item.id(), item.name(), item.icon(), item.priceInPaise(),
                estimate.estimatedGatewayFeeInPaise(), estimate.estimatedGatewayTaxInPaise(),
                estimate.totalPayableInPaise(), estimate.currency());
    }

    private static boolean matches(long amountInPaise, PaymentFees.Estimate estimate) {
        if (estimate == null || estimate.appreciationAmountInPaise() != amountInPaise
                || !"INR".equals(estimate.currency())) return false;
        long fee = estimate.estimatedGatewayFeeInPaise();
        long tax = estimate.estimatedGatewayTaxInPaise();
        if (fee < 0 || tax < 0) return false;
        try {
            return estimate.totalPayableInPaise() == Math.addExact(amountInPaise, Math.addExact(fee, tax));
        } catch (ArithmeticException overflow) {
            return false;
        }
    }
}
