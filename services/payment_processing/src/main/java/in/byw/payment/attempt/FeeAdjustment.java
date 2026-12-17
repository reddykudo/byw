package in.byw.payment.attempt;

import in.byw.payment.provider.PaymentProvider.GatewayCharges;

record FeeAdjustment(Long fee, Long tax) {
    static FeeAdjustment between(GatewayCharges previous, GatewayCharges current) {
        return new FeeAdjustment(change(previous.feeInMinorUnits(), current.feeInMinorUnits()),
                change(previous.taxInMinorUnits(), current.taxInMinorUnits()));
    }

    private static Long change(Long previous, Long current) {
        if (current == null || current.equals(previous)) {
            return null;
        }
        // The first verified zero is evidence. Missing observations leave the prior amount intact.
        return previous == null ? current : Math.subtractExact(current, previous);
    }

    boolean empty() {
        return fee == null && tax == null;
    }
}
