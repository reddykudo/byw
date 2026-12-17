package in.byw.contributor.profile.adapter.web;

import in.byw.contributor.domain.ContributorUsername;
import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.profile.application.PublicProfile;
import in.byw.contributor.profile.application.PublicProfileService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class PublicProfileController {
    private static final Logger logger = LoggerFactory.getLogger(PublicProfileController.class);

    private final PublicProfileService service;
    private final ApiResponses responses;

    PublicProfileController(PublicProfileService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/api/v1/public/contributors/{username}")
    ApiResponse<PublicProfile> profile(@PathVariable String username, HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "received").log("public_profile_request_received");
        if (request.getQueryString() != null
                || request.getInputStream().read() != -1) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "validating_username").log("contributor_step");
        if (!ContributorUsername.isValid(username)) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_username")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "loading_profile").log("contributor_step");
        var profile = service.getActiveProfile(username);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "loaded").log("public_profile_loaded");
        return responses.success("CONTRIBUTOR_FETCHED", "Contributor fetched.", profile);
    }
}
