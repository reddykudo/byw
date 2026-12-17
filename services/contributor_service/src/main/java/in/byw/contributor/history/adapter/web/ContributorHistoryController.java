package in.byw.contributor.history.adapter.web;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.auth.adapter.web.ContributorSessionAdapter;
import in.byw.contributor.history.application.ContributorHistoryService.Dashboard;
import in.byw.contributor.history.application.ContributorHistoryService.Transaction;
import in.byw.contributor.history.application.ContributorHistoryService.TransactionPage;
import in.byw.contributor.history.application.ContributorHistoryService;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class ContributorHistoryController {
    private static final Logger logger = LoggerFactory.getLogger(ContributorHistoryController.class);

    private final ContributorHistoryService history;
    private final ApiResponses responses;
    private final ContributorSessionAdapter sessions;

    ContributorHistoryController(ContributorHistoryService history, ApiResponses responses,
                                 ContributorSessionAdapter sessions) {
        this.history = history;
        this.responses = responses;
        this.sessions = sessions;
    }

    @GetMapping("/api/v1/contributors/me/transactions")
    ApiResponse<TransactionPage> transactions(HttpServletRequest request,
            @RequestParam(defaultValue = "20") int limit, @RequestParam(required = false) String cursor) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transactions")
                .addKeyValue("step", "received").log("transaction_list_request_received");
        RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(15));
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        if (request.getParameterMap().keySet().stream().anyMatch(key -> !key.equals("limit") && !key.equals("cursor"))
                || request.getContentLengthLong() > 0) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transactions")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String requestId = (String) request.getAttribute("X-Request-ID");
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transactions")
                .addKeyValue("step", "loading_page").log("contributor_step");
        var result = history.transactions(contributorId, limit, cursor, requestId, deadline);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "transactions")
                .addKeyValue("step", "prepared").log("transaction_page_prepared");
        return responses.success("TRANSACTIONS_FETCHED", "Transactions fetched.", result);
    }

    @GetMapping("/api/v1/contributors/me/transactions/{orderId}")
    ApiResponse<Transaction> transaction(HttpServletRequest request, @PathVariable UUID orderId) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transaction")
                .addKeyValue("step", "received").log("transaction_detail_request_received");
        RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(15));
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        if (request.getQueryString() != null || request.getContentLengthLong() > 0) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transaction")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String requestId = (String) request.getAttribute("X-Request-ID");
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "transaction")
                .addKeyValue("step", "loading_detail").log("contributor_step");
        var result = history.transaction(contributorId, orderId, requestId, deadline);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "transaction")
                .addKeyValue("step", "prepared").log("transaction_detail_prepared");
        return responses.success("TRANSACTION_FETCHED", "Transaction fetched.", result);
    }

    @GetMapping("/api/v1/contributors/me/dashboard")
    ApiResponse<Dashboard> dashboard(HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "dashboard")
                .addKeyValue("step", "received").log("dashboard_request_received");
        RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(10));
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        if (request.getQueryString() != null || request.getContentLengthLong() > 0) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "dashboard")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String requestId = (String) request.getAttribute("X-Request-ID");
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "dashboard")
                .addKeyValue("step", "loading_dashboard").log("contributor_step");
        var result = history.dashboard(contributorId, requestId, deadline);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "dashboard")
                .addKeyValue("step", "prepared").log("dashboard_totals_prepared");
        return responses.success("DASHBOARD_FETCHED", "Dashboard fetched.", result);
    }
}
