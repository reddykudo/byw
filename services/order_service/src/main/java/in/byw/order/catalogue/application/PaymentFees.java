package in.byw.order.catalogue.application;

import in.byw.order.application.Deadline;
public interface PaymentFees {
    record Estimate(long appreciationAmountInPaise, long estimatedGatewayFeeInPaise,
                    long estimatedGatewayTaxInPaise, long totalPayableInPaise, String currency) {}

    Estimate estimate(long amountInPaise, String requestId, Deadline deadline);
}
