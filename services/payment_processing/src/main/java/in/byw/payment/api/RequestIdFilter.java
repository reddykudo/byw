package in.byw.payment.api;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RequestIdFilter extends OncePerRequestFilter {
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
        try (var ignored = MDC.putCloseable("requestId", requestId)) {
            long started = System.nanoTime();
            try {
                chain.doFilter(request, response);
            } finally {
                org.slf4j.LoggerFactory.getLogger(RequestIdFilter.class).atInfo()
                        .addKeyValue("status", response.getStatus())
                        .addKeyValue("durationNanos", System.nanoTime() - started)
                        .log("payment_request_finished");
            }
        }
    }

    private String resolveId(HttpServletRequest request) {
        // Only enable forwarding behind an ingress that replaces client-supplied IDs.
        if (trustedIngress) {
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
