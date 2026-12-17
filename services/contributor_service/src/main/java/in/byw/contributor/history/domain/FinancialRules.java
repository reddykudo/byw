package in.byw.contributor.history.domain;



public final class FinancialRules {
    private FinancialRules() {}

    public static boolean accountingBalances(long gross, long commission, long net) {
        try {
            return gross == Math.addExact(commission, net);
        } catch (ArithmeticException overflow) {
            return false;
        }
    }
}
