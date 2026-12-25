package in.byw.order.api;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.function.LongSupplier;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
class InternalAccess implements HandlerInterceptor, WebMvcConfigurer {
    private static final Logger logger = LoggerFactory.getLogger(InternalAccess.class);

    private static void step(String step) {
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "internalAccess")
                .addKeyValue("step", step).log("order_step");
    }

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{43,128}");
    private final List<Credential> credentials = new ArrayList<>();

    private final LongSupplier nanoTime;

    @Autowired
    InternalAccess(Environment environment) {
        this(environment, System::nanoTime);
    }

    InternalAccess(Environment environment, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        String investigationKey = "INVESTIGATION_TO_ORDER_KEY";
        if (environment.containsProperty(investigationKey) || environment.containsProperty(investigationKey + "_PREVIOUS")) {
            if (!environment.matchesProfiles("sandbox") || environment.matchesProfiles("prod", "production")) {
                throw new IllegalStateException("Investigation access requires sandbox");
            }
            register(environment, investigationKey, Set.of("GET /internal/v1/operator/transactions"));
        }
        String operator = environment.getProperty("ORDER_OPERATOR_ID", "");
        if (!operator.isEmpty() || environment.containsProperty("OPERATOR_TO_ORDER_KEY")
                || environment.containsProperty("OPERATOR_TO_ORDER_KEY_PREVIOUS")) {
            if (!environment.matchesProfiles("sandbox") || environment.matchesProfiles("prod", "production")
                    || !operator.matches("[a-zA-Z][a-zA-Z0-9._-]{0,63}")) {
                throw new IllegalStateException("Invalid sandbox pricing operator configuration");
            }
            register(environment, "OPERATOR_TO_ORDER_KEY", Set.of(
                    "GET /internal/v1/operator/pricing",
                    "POST /internal/v1/operator/items",
                    "PATCH /internal/v1/operator/items/{itemId}",
                    "POST /internal/v1/operator/commissions"));
        }
        register(environment, "PAYMENT_TO_ORDER_KEY", Set.of(
                "POST /internal/v1/orders/payment-events"));
        register(environment, "CONTRIBUTOR_TO_ORDER_KEY", Set.of(
                "GET /internal/v1/contributors/{contributorId}/transactions",
                "GET /internal/v1/contributors/{contributorId}/transactions/{orderId}"));
    }

    private void register(Environment environment, String name, Set<String> routes) {
        String current = environment.getProperty(name, "");
        String previous = environment.getProperty(name + "_PREVIOUS", "");
        if (current.isEmpty()) {
            if (!previous.isEmpty() || environment.matchesProfiles("sandbox", "prod", "production")) {
                throw new IllegalStateException("Missing internal credential: " + name);
            }
            return; // Local scaffolds without credentials deny all calls from this caller.
        }
        CallerBudget budget = new CallerBudget();
        addCredential(current, routes, budget);
        if (!previous.isEmpty()) {
            addCredential(previous, routes, budget);
        }
    }

    private void addCredential(String key, Set<String> routes, CallerBudget budget) {
        if (!KEY.matcher(key).matches()) {
            throw new IllegalStateException("Invalid internal credential format");
        }
        byte[] bytes = key.getBytes(StandardCharsets.US_ASCII);
        for (Credential credential : credentials) {
            if (MessageDigest.isEqual(credential.key(), bytes)) {
                throw new IllegalStateException("Internal credentials must be distinct");
            }
        }
        credentials.add(new Credential(bytes, routes, budget));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/internal/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        step("validateCredential");
        var headers = request.getHeaders("X-Internal-API-Key");
        String key = headers.hasMoreElements() ? headers.nextElement() : "";
        if (headers.hasMoreElements() || !KEY.matcher(key).matches()) {
            step("denied");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        step("matchCaller");
        Credential matched = null;
        byte[] supplied = key.getBytes(StandardCharsets.US_ASCII);
        for (Credential credential : credentials) {
            if (MessageDigest.isEqual(credential.key(), supplied)) {
                matched = credential;
            }
        }
        if (matched == null) {
            step("denied");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        step("checkScope");
        String route = request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!matched.routes().contains(route)) {
            step("denied");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        step("checkRateLimit");
        matched.budget().consume(nanoTime.getAsLong());
        int seconds = switch (route) {
            case "POST /internal/v1/payments/orders", "POST /internal/v1/payments/orders/by-order/{orderId}/retry",
                 "POST /internal/v1/orders/payment-events" -> 15;
            default -> 5;
        };
        step("setDeadline");
        request.setAttribute(RequestDeadline.class.getName(), new RequestDeadline(Duration.ofSeconds(seconds)));
        return true;
    }

    private record Credential(byte[] key, Set<String> routes, CallerBudget budget) {}
}
