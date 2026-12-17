package in.byw.order.lifecycle.application;

@FunctionalInterface
public interface LifecycleLog {
    void record(String operation, String step);
}
