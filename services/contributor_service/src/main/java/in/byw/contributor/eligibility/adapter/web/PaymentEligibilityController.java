package in.byw.contributor.eligibility.adapter.web;

import in.byw.contributor.domain.ContributorUsername;
import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.eligibility.application.PaymentEligibilityService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class PaymentEligibilityController {
    private static final Logger logger = LoggerFactory.getLogger(PaymentEligibilityController.class);

    private final PaymentEligibilityService service;
    private final ApiResponses responses;

    PaymentEligibilityController(PaymentEligibilityService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/internal/v1/contributors/eligibility")
    ApiResponse<PaymentEligibilityService.Result> eligibility(HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                .addKeyValue("step", "received").log("payment_eligibility_request_received");
        String username = request.getParameter("username");
        String id = request.getParameter("contributorId");
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                .addKeyValue("step", "checking_lookup_shape").log("contributor_step");
        if (request.getParameterMap().size() != 1 || request.getInputStream().read() != -1
                || (username == null && id == null)
                || (username != null && (!ContributorUsername.isValid(username) || request.getParameterValues("username").length != 1))
                || (id != null && request.getParameterValues("contributorId").length != 1)) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_lookup")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        UUID contributorId;
        try {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                    .addKeyValue("step", "validating_lookup").log("contributor_step");
            contributorId = id == null ? null : PaymentEligibilityService.parseId(id);
        } catch (IllegalArgumentException invalid) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "invalid_identifier")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                .addKeyValue("step", "checking_eligibility").log("contributor_step");
        var result = service.find(username, contributorId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "eligibility")
                .addKeyValue("step", "evaluated").log("payment_eligibility_evaluated");
        return responses.success("CONTRIBUTOR_ELIGIBILITY_FETCHED", "Contributor eligibility fetched successfully", result);
    }
}
