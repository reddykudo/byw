package in.byw.contributor.auth.adapter.web;

import in.byw.contributor.auth.application.ContributorAuthenticationService;
import in.byw.contributor.auth.application.ContributorSessionService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@Profile("sandbox")
public class ContributorSessionAdapter {
    private static final Logger logger = LoggerFactory.getLogger(ContributorSessionAdapter.class);

    private final ContributorSessionService sessions;

    ContributorSessionAdapter(ContributorSessionService sessions) {
        this.sessions = sessions;
    }

    void start(HttpServletRequest request, ContributorAuthenticationService.AuthenticatedContributor contributor,
               CsrfTokenAdapter csrfTokenService) {
        HttpSession session = request.getSession(true);
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "start")
                .addKeyValue("step", "rotating_session_id").log("contributor_step");
        request.changeSessionId();
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "start")
                .addKeyValue("step", "setting_inactivity_timeout").log("contributor_step");
        session.setMaxInactiveInterval(Math.toIntExact(ContributorSessionService.LIFETIME.toSeconds()));
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "start")
                .addKeyValue("step", "binding_identity").log("contributor_step");
        session.setAttribute("contributorId", contributor.contributorId().toString());
        session.setAttribute(org.springframework.session.FindByIndexNameSessionRepository.PRINCIPAL_NAME_INDEX_NAME,
                contributor.contributorId().toString());
        session.setAttribute("mustChangePassword", contributor.mustChangePassword());
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "start")
                .addKeyValue("step", "rotating_csrf").log("contributor_step");
        csrfTokenService.rotate(session);
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "start")
                .addKeyValue("step", "setting_absolute_expiry").log("contributor_step");
        session.setAttribute("absoluteExpiresAt", sessions.absoluteExpiry());
    }

    public boolean isAuthenticated(HttpSession session) {
        return authenticatedIdentity(session) != null;
    }

    public UUID requireContributor(HttpSession session, boolean allowForcedPasswordChange) {
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "requireContributor")
                .addKeyValue("step", "checking_identity").log("contributor_step");
        UUID contributorId = authenticatedIdentity(session);
        if (contributorId == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "requireContributor")
                .addKeyValue("step", "checking_access").log("contributor_step");
        boolean restricted = Boolean.TRUE.equals(session.getAttribute("mustChangePassword"));
        if (!sessions.permitsAccess(restricted, allowForcedPasswordChange)) {
            logger.atInfo().addKeyValue("layer", "adapter").addKeyValue("operation", "requireContributor")
                    .addKeyValue("step", "access_denied").log("contributor_step");
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        return contributorId;
    }

    private UUID authenticatedIdentity(HttpSession session) {
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                .addKeyValue("step", "reading_session").log("contributor_step");
        if (session == null) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                    .addKeyValue("step", "session_absent").log("contributor_step");
            return null;
        }
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                .addKeyValue("step", "reading_identity").log("contributor_step");
        Object contributorValue = session.getAttribute("contributorId");
        Object expiresValue = session.getAttribute("absoluteExpiresAt");
        if (!(contributorValue instanceof String contributorIdValue)
                || !(expiresValue instanceof Instant absoluteExpiresAt)) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "missing_session_attributes").log("contributor_step");
            invalidate(session);
            return null;
        }
        UUID contributorId;
        try {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                    .addKeyValue("step", "validating_identity").log("contributor_step");
            contributorId = UUID.fromString(contributorIdValue);
        } catch (IllegalArgumentException invalidIdentity) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_identity").log("contributor_step");
            invalidate(session);
            return null;
        }
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                .addKeyValue("step", "checking_expiry_and_status").log("contributor_step");
        if (!sessions.isActive(contributorId, absoluteExpiresAt)) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "authenticatedIdentity")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "session_unavailable").log("contributor_step");
            invalidate(session);
            return null;
        }
        return contributorId;
    }

    private static void invalidate(HttpSession session) {
        try {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "invalidate")
                    .addKeyValue("step", "invalidating_session").log("contributor_step");
            session.invalidate();
        } catch (IllegalStateException alreadyExpired) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "invalidate")
                    .addKeyValue("step", "already_invalidated").log("contributor_step");
            // Concurrent expiry or logout already removed the session.
        }
    }
}
