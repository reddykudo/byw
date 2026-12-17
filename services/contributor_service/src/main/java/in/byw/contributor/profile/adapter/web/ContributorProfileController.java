package in.byw.contributor.profile.adapter.web;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.auth.adapter.web.ContributorSessionAdapter;
import in.byw.contributor.auth.adapter.web.CsrfTokenAdapter;
import in.byw.contributor.profile.application.ContributorProfile;
import in.byw.contributor.profile.application.ContributorProfileService;
import in.byw.contributor.profile.application.ProfileUpdate;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class ContributorProfileController {
    private static final Logger logger = LoggerFactory.getLogger(ContributorProfileController.class);

    private final ContributorProfileService profileService;
    private final ContributorSessionAdapter sessions;
    private final CsrfTokenAdapter csrfTokenService;
    private final ApiResponses responses;

    ContributorProfileController(ContributorProfileService profileService,
                                 ContributorSessionAdapter sessions, CsrfTokenAdapter csrfTokenService,
                                 ApiResponses responses) {
        this.profileService = profileService;
        this.sessions = sessions;
        this.csrfTokenService = csrfTokenService;
        this.responses = responses;
    }

    @GetMapping("/api/v1/contributors/me")
    ApiResponse<ContributorProfile> profile(HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "received").log("own_profile_request_received");
        rejectUnexpectedGetInput(request);
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "session_authorized").log("contributor_step");
        ContributorProfile result = profileService.getProfile(contributorId);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "profile")
                .addKeyValue("step", "loaded").log("own_profile_loaded");
        return responses.success("PROFILE_FETCHED", "Profile fetched.", result);
    }

    private static void rejectUnexpectedGetInput(HttpServletRequest request) {
        try {
            if (request.getQueryString() != null || request.getInputStream().read() != -1) {
                logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedGetInput")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (java.io.IOException failure) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedGetInput")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "body_read_failed")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    @PatchMapping(path = "/api/v1/contributors/me/profile", consumes = "multipart/form-data")
    ApiResponse<ContributorProfile> updateProfile(HttpServletRequest request,
                                       @RequestPart(value = "profile", required = false) String update,
                                       @RequestPart(value = "picture", required = false) MultipartFile picture) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                .addKeyValue("step", "received").log("profile_patch_request_received");
        in.byw.contributor.auth.adapter.web.CsrfProtection.require(request, csrfTokenService);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                .addKeyValue("step", "checking_parts").log("contributor_step");
        rejectUnexpectedMultipartParts(request);
        if (update == null && (picture == null || picture.isEmpty())) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "empty_patch")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                .addKeyValue("step", "parsing_patch").log("contributor_step");
        ProfileUpdate changes = ProfileUpdateParser.parse(update, picture);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                .addKeyValue("step", "applying_patch").log("contributor_step");
        ContributorProfile result = profileService.update(contributorId, changes);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "updateProfile")
                .addKeyValue("step", "applied").log("profile_patch_applied");
        return responses.success("PROFILE_UPDATED", "Profile updated.", result);
    }

    private static void rejectUnexpectedMultipartParts(HttpServletRequest request) {
        try {
            var parts = request.getParts();
            long profileCount = parts.stream().filter(part -> part.getName().equals("profile")).count();
            long pictureCount = parts.stream().filter(part -> part.getName().equals("picture")).count();
            if (parts.size() != profileCount + pictureCount || profileCount > 1 || pictureCount > 1) {
                logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedMultipartParts")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_parts")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (ServletException | java.io.IOException failure) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedMultipartParts")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "multipart_read_failed")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

}
