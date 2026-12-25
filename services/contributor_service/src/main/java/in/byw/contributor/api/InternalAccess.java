package in.byw.contributor.api;

import in.byw.contributor.application.RequestDeadline;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{43,128}");
    private final List<Credential> credentials = new ArrayList<>();

    private static final String REVIEW =
            "PATCH /internal/v1/contributors/{contributorId}/payment-accounts/{paymentAccountId}";
    private static final Set<String> BANK_ROUTES = Set.of(REVIEW,
            "GET /internal/v1/operator/payment-accounts",
            "PATCH /internal/v1/operator/contributors/{contributorId}/payment-accounts/{paymentAccountId}");
    private final String operatorId;
    private final String managerId;
    private static final String MANAGEMENT = "/internal/v1/operator/contributors";
    private final LongSupplier nanoTime;

    @Autowired
    InternalAccess(Environment environment) {
        this(environment, System::nanoTime);
    }

    InternalAccess(Environment environment, LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        register(environment, "ORDER_TO_CONTRIBUTOR_KEY", Set.of(
                "GET /internal/v1/contributors/eligibility"));
        managerId = environment.getProperty("CONTRIBUTOR_MANAGER_ID", "");
        if (!managerId.isEmpty() || environment.containsProperty("MANAGER_TO_CONTRIBUTOR_KEY")) {
            if (!managerId.matches("[a-zA-Z][a-zA-Z0-9._-]{0,63}") || !environment.matchesProfiles("sandbox")
                    || environment.matchesProfiles("prod", "production")) {
                throw new IllegalStateException("Invalid sandbox manager configuration");
            }
            register(environment, "MANAGER_TO_CONTRIBUTOR_KEY", Set.of(
                    "GET /internal/v1/operator/categories", "GET " + MANAGEMENT, "POST " + MANAGEMENT,
                    "GET " + MANAGEMENT + "/{id}", "PATCH " + MANAGEMENT + "/{id}",
                    "PATCH " + MANAGEMENT + "/{id}/status", "POST " + MANAGEMENT + "/{id}/password-reset"));
        }
        String operatorKey = environment.getProperty("OPERATOR_TO_CONTRIBUTOR_KEY", "");
        operatorId = environment.getProperty("CONTRIBUTOR_OPERATOR_ID", "");
        if (!operatorKey.isEmpty() || !operatorId.isEmpty()) {
            if (operatorKey.isEmpty() || !operatorId.matches("[a-zA-Z][a-zA-Z0-9._-]{0,63}")
                    || !environment.matchesProfiles("sandbox") || environment.matchesProfiles("prod", "production")) {
                throw new IllegalStateException("Invalid sandbox operator configuration");
            }
            register(environment, "OPERATOR_TO_CONTRIBUTOR_KEY", BANK_ROUTES);
        }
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
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                .addKeyValue("step", "started").log("internal_access_check_started");
        var headers = request.getHeaders("X-Internal-API-Key");
        String key = headers.hasMoreElements() ? headers.nextElement() : "";
        if (headers.hasMoreElements() || !KEY.matcher(key).matches()) {
            logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                    .addKeyValue("step", "denied").log("internal_access_denied");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                .addKeyValue("step", "matching_credentials").log("contributor_step");
        Credential matched = null;
        byte[] supplied = key.getBytes(StandardCharsets.US_ASCII);
        for (Credential credential : credentials) {
            if (MessageDigest.isEqual(credential.key(), supplied)) {
                matched = credential;
            }
        }
        if (matched == null) {
            logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                    .addKeyValue("step", "denied").log("internal_access_denied");
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                .addKeyValue("step", "checking_scope").log("contributor_step");
        String route = request.getMethod() + " " + request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (!matched.routes().contains(route)) {
            logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                    .addKeyValue("step", "forbidden").log("internal_access_forbidden");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        try {
            logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                    .addKeyValue("step", "checking_budget").log("contributor_step");
            matched.budget().consume(nanoTime.getAsLong());
        } catch (RateLimitExceeded exhausted) {
            logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                    .addKeyValue("step", "rate_limited").log("internal_access_rate_limited");
            throw exhausted;
        }
        if (route.contains(" /internal/v1/operator/")) request.setAttribute("authenticatedOperatorId", managerId);
        if (BANK_ROUTES.contains(route)) request.setAttribute("authenticatedOperatorId", operatorId);
        int seconds = switch (route) {
            case "POST /internal/v1/payments/orders", "POST /internal/v1/payments/orders/by-order/{orderId}/retry",
                 "POST /internal/v1/orders/payment-events" -> 15;
            default -> 5;
        };
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                .addKeyValue("step", "setting_deadline").log("contributor_step");
        request.setAttribute(RequestDeadline.class.getName(), new RequestDeadline(Duration.ofSeconds(seconds)));
        logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "preHandle")
                .addKeyValue("step", "allowed").log("internal_access_allowed");
        return true;
    }

    private record Credential(byte[] key, Set<String> routes, CallerBudget budget) {}
}
