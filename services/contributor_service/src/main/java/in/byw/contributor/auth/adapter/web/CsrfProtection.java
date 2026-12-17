package in.byw.contributor.auth.adapter.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class CsrfProtection {
    private static final Logger logger = LoggerFactory.getLogger(CsrfProtection.class);
    private CsrfProtection() {}

    public static void require(HttpServletRequest request, CsrfTokenAdapter csrfTokenService) {
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "require")
                .addKeyValue("step", "started").log("csrf_check_started");
        HttpSession session = request.getSession(false);
        String expected = session == null ? null
                : (String) session.getAttribute(CsrfTokenAdapter.SESSION_ATTRIBUTE);
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "require")
                .addKeyValue("step", "reading_header").log("contributor_step");
        String supplied = request.getHeader("X-CSRF-TOKEN");
        logger.atDebug().addKeyValue("layer", "security").addKeyValue("operation", "require")
                .addKeyValue("step", "verifying_token").log("contributor_step");
        if (!csrfTokenService.matches(expected, supplied)) {
            logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "require")
                    .addKeyValue("step", "denied").log("csrf_check_denied");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        logger.atInfo().addKeyValue("layer", "security").addKeyValue("operation", "require")
                .addKeyValue("step", "passed").log("csrf_check_passed");
    }
}
