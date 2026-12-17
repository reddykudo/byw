package in.byw.payment.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FeeCalculator {
    private final int feeBasisPoints;
    private final int taxBasisPoints;

    public FeeCalculator(@Value("${GATEWAY_FEE_BPS:-1}") int feeBasisPoints,
                         @Value("${GATEWAY_TAX_BPS:-1}") int taxBasisPoints) {
        this.feeBasisPoints = feeBasisPoints;
        this.taxBasisPoints = taxBasisPoints;
    }

    public record Estimate(long appreciationAmountInPaise, long estimatedGatewayFeeInPaise,
                           long estimatedGatewayTaxInPaise, long totalPayableInPaise, String currency) {}

    public Estimate estimate(long amountInPaise, String currency) {
        if (amountInPaise <= 0 || amountInPaise % 100 != 0 || !"INR".equals(currency)) {
            throw new IllegalArgumentException("Expected a positive whole-rupee INR amount");
        }
        if (feeBasisPoints < 0 || feeBasisPoints > 2000 || taxBasisPoints < 0 || taxBasisPoints > 2000) {
            throw new IllegalStateException("Gateway rates unavailable or invalid");
        }

        // Starting at the lower bound and applying the monotone quote finds the smallest solution.
        long total = amountInPaise;
        for (int iteration = 0; iteration < 64; iteration++) {
            long fee = roundedShare(total, feeBasisPoints);
            long tax = roundedShare(fee, taxBasisPoints);
            long next = Math.addExact(amountInPaise, Math.addExact(fee, tax));
            if (next == total) {
                return new Estimate(amountInPaise, fee, tax, total, currency);
            }
            total = next;
        }
        throw new IllegalStateException("Gateway estimate failed to converge");
    }

    private static long roundedShare(long amount, int basisPoints) {
        return BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(basisPoints, 4))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }
}
