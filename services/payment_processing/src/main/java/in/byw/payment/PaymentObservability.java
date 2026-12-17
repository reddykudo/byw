package in.byw.payment;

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
class PaymentObservability {
    private static final Logger logger = LoggerFactory.getLogger(PaymentObservability.class);
    private final MeterRegistry registry;

    PaymentObservability(MeterRegistry registry) {
        this.registry = registry;
    }

    @Around("execution(* in.byw.payment..*Controller.*(..))")
    Object controller(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "controller");
    }

    @Around("execution(* in.byw.payment..*Service.*(..)) || execution(* in.byw.payment..FeeCalculator.*(..))"
            + " || execution(* in.byw.payment..WebhookReceiver.*(..))")
    Object service(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "service");
    }

    @Around("execution(* in.byw.payment..*Repository.*(..)) || execution(* in.byw.payment..*Store.*(..))"
            + " || execution(* in.byw.payment..WebhookInbox.*(..)) || execution(* in.byw.payment..WebhookJobs.*(..))")
    Object repository(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "repository");
    }

    @Around("execution(* in.byw.payment..OrderEventClient.*(..)) || execution(* in.byw.payment..*Worker.*(..)) || execution(* in.byw.payment..OrderDelivery.*(..))"
            + " || execution(* in.byw.payment..*Adapter.*(..)) || execution(* in.byw.payment..RazorpaySignatures.*(..))")
    Object adapter(ProceedingJoinPoint call) throws Throwable {
        return measure(call, "adapter");
    }

    @Around("execution(* in.byw.payment.api.ApiExceptionHandler.*(..))"
            + " || execution(* in.byw.payment.api.ApiResponses.*(..))")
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
                .addKeyValue("step", "started").log("payment_operation_started");
        try {
            Object result = call.proceed();
            outcome = "returned";
            return result;
        } catch (Throwable failure) {
            logger.atDebug().addKeyValue("layer", layer).addKeyValue("operation", operation)
                    .addKeyValue("failureType", failure.getClass().getSimpleName())
                    .addKeyValue("step", "failed").log("payment_operation_failed");
            throw failure;
        } finally {
            long nanos = sample.stop(registry.timer("payment.operation",
                    "layer", layer, "operation", operation, "outcome", outcome));
            var completion = "service".equals(layer) || "controller".equals(layer)
                    ? logger.atInfo() : logger.atDebug();
            completion.addKeyValue("layer", layer).addKeyValue("operation", operation)
                    .addKeyValue("outcome", outcome).addKeyValue("durationNanos", nanos)
                    .addKeyValue("step", "finished").log("payment_operation");
        }
    }
}
