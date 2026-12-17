package in.byw.contributor;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Aspect
@Component
class ContributorObservability {
    private static final Logger logger = LoggerFactory.getLogger(ContributorObservability.class);
    private final MeterRegistry registry;

    ContributorObservability(MeterRegistry registry) {
        this.registry = registry;
    }

    @Around("execution(* in.byw.contributor..*Controller.*(..))")
    Object controller(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "controller");
    }

    @Around("execution(* in.byw.contributor..*Service.*(..))")
    Object service(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "service");
    }

    @Around("execution(* in.byw.contributor..*Repository.*(..))")
    Object repository(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "repository");
    }

    @Around("execution(* in.byw.contributor..*Client.*(..)) || execution(* in.byw.contributor..*Storage.*(..))"
            + " || execution(* in.byw.contributor..*Adapter.*(..)) || execution(* in.byw.contributor..*Hashing.*(..))")
    Object adapter(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "adapter");
    }

    @Around("execution(* in.byw.contributor.api.ApiExceptionHandler.*(..))"
            + " || execution(* in.byw.contributor.api.ApiResponses.*(..))")
    Object api(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "api");
    }

    private Object measure(ProceedingJoinPoint call, String layer) throws Throwable {
        // Only code-defined values. Arguments, results and exception messages can contain PII.
        var signature = call.getSignature();
        String operation = signature.getDeclaringType().getSimpleName() + "." + signature.getName();
        Timer.Sample sample = Timer.start(registry);
        String outcome = "exception";
        logger.atDebug().addKeyValue("layer", layer).addKeyValue("operation", operation)
                .addKeyValue("step", "started").log("contributor_operation_started");
        try {
            Object result = call.proceed();
            outcome = "returned";
            return result;
        } catch (Throwable failure) {
            logger.atDebug().addKeyValue("layer", layer).addKeyValue("operation", operation)
                    .addKeyValue("failureType", failure.getClass().getSimpleName())
                    .addKeyValue("step", "failed").log("contributor_operation_failed");
            throw failure;
        } finally {
            long nanos = sample.stop(registry.timer("contributor.operation",
                    "layer", layer, "operation", operation, "outcome", outcome));
            logger.atInfo().addKeyValue("layer", layer).addKeyValue("operation", operation)
                    .addKeyValue("outcome", outcome).addKeyValue("durationNanos", nanos)
                    .addKeyValue("step", "finished").log("contributor_operation");
        }
    }
}
