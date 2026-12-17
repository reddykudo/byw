package in.byw.order.lifecycle.application;

public final class OrderProblem extends RuntimeException {
    public final int status;
    public OrderProblem(int status, String code) {
        super(code);
        this.status = status;
    }
    public static OrderProblem conflict(String code) { return new OrderProblem(409, code); }
    public static OrderProblem invalidPayment() { return new OrderProblem(502, "INVALID_UPSTREAM_RESPONSE"); }
    public static OrderProblem unavailable() { return new OrderProblem(503, "SERVICE_UNAVAILABLE"); }
}
