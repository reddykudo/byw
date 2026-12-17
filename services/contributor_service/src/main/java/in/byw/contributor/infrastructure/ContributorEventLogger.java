package in.byw.contributor.infrastructure;

import in.byw.contributor.application.ContributorEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class ContributorEventLogger implements ContributorEvents {
    private static final Logger logger = LoggerFactory.getLogger(ContributorEventLogger.class);

    @Override
    public void progress(Policy policy, Step step) {
        logger.atDebug().addKeyValue("layer", "service").addKeyValue("operation", policy.name())
                .addKeyValue("step", step.name()).log("contributor_step");
    }

    @Override
    public void checking(Policy policy) {
        logger.atDebug().addKeyValue("layer", "domain").addKeyValue("policy", policy.name())
                .addKeyValue("operation", policy.name()).addKeyValue("step", "checking").log("policy_check_started");
    }

    @Override
    public void validated(Policy policy) {
        logger.atInfo().addKeyValue("layer", "domain").addKeyValue("policy", policy.name())
                .addKeyValue("operation", policy.name()).addKeyValue("step", "validated").log("policy_validated");
    }

    @Override
    public void loginDenied() {
        logger.atWarn().addKeyValue("layer", "service").addKeyValue("operation", "LOGIN")
                .addKeyValue("step", "finished").addKeyValue("result", "denied").log("contributor_login");
    }

    @Override
    public void loginSucceeded() {
        logger.atInfo().addKeyValue("layer", "service").addKeyValue("operation", "LOGIN")
                .addKeyValue("step", "finished").addKeyValue("result", "success").log("contributor_login");
    }

    @Override
    public void passwordChanged() {
        logger.atInfo().addKeyValue("layer", "service").addKeyValue("operation", "PASSWORD_CHANGE")
                .addKeyValue("step", "committed").addKeyValue("result", "success").log("contributor_password_change");
    }

    @Override
    public void profileUpdated(int changedFieldCount, boolean pictureChanged) {
        logger.atInfo().addKeyValue("layer", "service").addKeyValue("operation", "PROFILE_UPDATE")
                .addKeyValue("step", "committed").addKeyValue("result", "success")
                .addKeyValue("changedFieldCount", changedFieldCount)
                .addKeyValue("pictureChanged", pictureChanged).log("contributor_profile_update");
    }
}
