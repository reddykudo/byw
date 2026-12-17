package in.byw.contributor.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RequestIdFilter extends OncePerRequestFilter {
    private static final Logger logger = LoggerFactory.getLogger(RequestIdFilter.class);
    static final String HEADER = "X-Request-ID";
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9_-]{1,100}");
    private final boolean trustedIngress;

    RequestIdFilter(@Value("${app.trusted-ingress:false}") boolean trustedIngress) {
        this.trustedIngress = trustedIngress;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String requestId = resolveId(request);
        request.setAttribute(HEADER, requestId);
        response.setHeader(HEADER, requestId);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        long startedAt = System.nanoTime();
        try (var ignored = MDC.putCloseable("requestId", requestId)) {
            logger.atDebug().addKeyValue("layer", "http")
                    .addKeyValue("operation", "request").addKeyValue("step", "received").log("http_request_started");
            boolean completed = false;
            try {
                chain.doFilter(request, response);
                completed = true;
            } finally {
                logCompletion(request, completed ? response.getStatus() : 500, startedAt);
            }
        }
    }

    private void logCompletion(HttpServletRequest request, int status, long startedAt) {
        Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String template = route instanceof String pattern ? pattern : "unmatched";
        var event = status >= 500 ? logger.atError() : logger.atInfo();
        event.addKeyValue("layer", "http").addKeyValue("route", template)
                .addKeyValue("operation", "request").addKeyValue("step", "finished")
                .addKeyValue("status", status)
                .addKeyValue("durationMs", (System.nanoTime() - startedAt) / 1_000_000)
                .log("http_request");
    }

    private String resolveId(HttpServletRequest request) {
        // Only enable forwarding behind an ingress that replaces client-supplied IDs.
        if (request.getRequestURI().startsWith("/internal/")) {
            var ids = request.getHeaders(HEADER);
            if (ids.hasMoreElements()) {
                String id = ids.nextElement();
                if (!ids.hasMoreElements() && id.matches("(?i)[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}")) {
                    return id;
                }
            }
        } else if (trustedIngress) {
            var headers = request.getHeaders(HEADER);
            if (headers.hasMoreElements()) {
                String value = headers.nextElement();
                if (!headers.hasMoreElements() && SAFE_ID.matcher(value).matches()) {
                    return value;
                }
            }
        }
        return UUID.randomUUID().toString();
    }
}
