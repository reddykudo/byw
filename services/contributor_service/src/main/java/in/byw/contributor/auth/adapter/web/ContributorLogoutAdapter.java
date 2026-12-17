package in.byw.contributor.auth.adapter.web;

import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("sandbox")
class ContributorLogoutAdapter {
    private static final Logger logger = LoggerFactory.getLogger(ContributorLogoutAdapter.class);

    void logout(HttpSession session) {
        logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "logout")
                .addKeyValue("step", "checking_session").log("contributor_step");
        if (session == null) return;
        try {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "logout")
                    .addKeyValue("step", "invalidating_session").log("contributor_step");
            session.invalidate();
        } catch (IllegalStateException alreadyInvalidated) {
            logger.atDebug().addKeyValue("layer", "adapter").addKeyValue("operation", "logout")
                    .addKeyValue("step", "already_invalidated").log("contributor_step");
            // Concurrent logout already removed the server-side session.
        }
    }
}
