package in.byw.payment.pricing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FeeCalculatorTest {
    @Test
    void matchesDocumentedEstimateAndZeroRates() {
        assertEquals(new FeeCalculator.Estimate(10000, 205, 37, 10242, "INR"),
                new FeeCalculator(200, 1800).estimate(10000, "INR"));
        assertEquals(new FeeCalculator.Estimate(100, 0, 0, 100, "INR"),
                new FeeCalculator(0, 0).estimate(100, "INR"));
    }

    @Test
    void agreesWithExhaustiveSearchForSmallestRoundedSolution() {
        for (int fee = 0; fee <= 2000; fee += 25) {
            for (int tax = 0; tax <= 2000; tax += 100) {
                FeeCalculator calculator = new FeeCalculator(fee, tax);
                for (long amount = 100; amount <= 1000; amount += 100) {
                    long expected = amount;
                    while (expected <= 2 * amount) {
                        long roundedFee = (expected * fee + 5000) / 10000;
                        long roundedTax = (roundedFee * tax + 5000) / 10000;
                        if (expected == amount + roundedFee + roundedTax) {
                            break;
                        }
                        expected++;
                    }
                    assertEquals(expected, calculator.estimate(amount, "INR").totalPayableInPaise());
                }
            }
        }
    }

    @Test
    void handlesLargeIntermediateProductsAndRejectsUnrepresentableTotals() {
        var calculator = new FeeCalculator(2000, 2000);
        assertTrue(calculator.estimate(6_000_000_000_000_000_000L, "INR").totalPayableInPaise() > 0);
        assertThrows(ArithmeticException.class, () -> calculator.estimate(Long.MAX_VALUE - 7, "INR"));
    }

    @Test
    void failsClosedOnInvalidConfiguration() {
        assertThrows(IllegalStateException.class, () -> new FeeCalculator(-1, 0).estimate(100, "INR"));
        assertThrows(IllegalStateException.class, () -> new FeeCalculator(0, 2001).estimate(100, "INR"));
    }
}
