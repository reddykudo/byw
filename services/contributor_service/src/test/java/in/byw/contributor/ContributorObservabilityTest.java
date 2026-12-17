package in.byw.contributor;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import static org.junit.jupiter.api.Assertions.*;

class ContributorObservabilityTest {
    static class ExampleService {
        String read(String value) {
            if (value.isEmpty()) throw new IllegalArgumentException();
            return value;
        }
    }

    @Test
    void operationTagsStayConstantAcrossInputsAndFailuresPropagate() {
        var registry = new SimpleMeterRegistry();
        try {
            var factory = new AspectJProxyFactory(new ExampleService());
            factory.addAspect(new ContributorObservability(registry));
            ExampleService service = factory.getProxy();
            assertEquals("private", service.read("private"));
            service.read("another");
            assertThrows(IllegalArgumentException.class, () -> service.read(""));
            assertEquals(2, registry.getMeters().size());
            assertEquals(2, registry.get("contributor.operation").tags("layer", "service",
                    "operation", "ExampleService.read", "outcome", "returned").timer().count());
            assertEquals(1, registry.get("contributor.operation").tag("outcome", "exception").timer().count());
        } finally {
            registry.close();
        }
    }
}
