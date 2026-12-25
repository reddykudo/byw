package in.byw.contributor.paymentaccount.adapter.web;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.api.CallerBudget;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.auth.adapter.web.ContributorSessionAdapter;
import in.byw.contributor.auth.adapter.web.CsrfProtection;
import in.byw.contributor.auth.adapter.web.CsrfTokenAdapter;
import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import in.byw.contributor.paymentaccount.domain.PaymentAccount;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox")
class PaymentAccountController {
    private static final String SELF = "/api/v1/contributors/me/payment-accounts";
    private final PaymentAccountService service;
    private final ContributorSessionAdapter sessions;
    private final CsrfTokenAdapter csrf;
    private final ApiResponses responses;
    private final JsonMapper mapper;
    private final LinkedHashMap<UUID, CallerBudget> budgets = new LinkedHashMap<>(16, 0.75f, true);

    PaymentAccountController(PaymentAccountService service, ContributorSessionAdapter sessions,
                             CsrfTokenAdapter csrf, ApiResponses responses, JsonMapper mapper) {
        this.service = service;
        this.sessions = sessions;
        this.csrf = csrf;
        this.responses = responses;
        this.mapper = mapper;
    }

    @PostMapping(path = SELF, consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<PaymentAccountService.Created> submit(HttpServletRequest request) throws IOException {
        UUID contributorId = authenticatedContributor(request);
        CsrfProtection.require(request, csrf);
        var details = read(request, PaymentAccountService.Details.class);
        return responses.success("PAYMENT_ACCOUNT_CREATED", "Bank account submitted successfully",
                service.submit(contributorId, details));
    }

    @GetMapping(SELF)
    ApiResponse<PaymentAccountService.Accounts> list(HttpServletRequest request) throws IOException {
        UUID contributorId = authenticatedContributor(request);
        if (request.getQueryString() != null || !request.getParameterMap().isEmpty()
                || request.getInputStream().read() != -1) {
            throw new ContributorFailure.InvalidInput();
        }
        return responses.success("PAYMENT_ACCOUNTS_FETCHED", "Bank accounts fetched successfully",
                service.list(contributorId));
    }

    @PatchMapping(path = "/internal/v1/contributors/{contributorId}/payment-accounts/{paymentAccountId}",
            consumes = "application/json")
    ApiResponse<PaymentAccount> review(@PathVariable UUID contributorId, @PathVariable UUID paymentAccountId,
                                       HttpServletRequest request) throws IOException {
        String operatorId = (String) request.getAttribute("authenticatedOperatorId");
        var review = read(request, PaymentAccountService.Review.class);
        return responses.success("PAYMENT_ACCOUNT_UPDATED", "Bank account updated successfully",
                service.review(operatorId, contributorId, paymentAccountId, review));
    }

    @GetMapping("/internal/v1/operator/payment-accounts")
    ApiResponse<PaymentAccountService.Queue> queue(HttpServletRequest request) throws IOException {
        var parameters = request.getParameterMap();
        if (request.getInputStream().read() != -1 || !java.util.Set.of("username", "filter", "page")
                .containsAll(parameters.keySet()) || parameters.values().stream().anyMatch(values -> values.length != 1)) {
            throw new ContributorFailure.InvalidInput();
        }
        var queue = service.queue(parameters.getOrDefault("username", new String[]{""})[0],
                parameters.getOrDefault("filter", new String[]{"PENDING"})[0],
                parameters.getOrDefault("page", new String[]{"1"})[0]);
        return responses.success("PAYMENT_ACCOUNT_QUEUE_FETCHED", "Bank account reviews fetched.", queue);
    }

    @PatchMapping(path = "/internal/v1/operator/contributors/{contributorId}/payment-accounts/{paymentAccountId}",
            consumes = "application/json")
    ApiResponse<PaymentAccount> decide(@PathVariable UUID contributorId, @PathVariable UUID paymentAccountId,
                                       HttpServletRequest request) throws IOException {
        var decision = read(request, PaymentAccountService.Decision.class);
        String operatorId = (String) request.getAttribute("authenticatedOperatorId");
        return responses.success("PAYMENT_ACCOUNT_UPDATED", "Bank account updated successfully",
                service.decide(operatorId, contributorId, paymentAccountId, decision));
    }

    private UUID authenticatedContributor(HttpServletRequest request) {
        UUID contributorId = sessions.requireContributor(request.getSession(false), false);
        synchronized (budgets) {
            budgets.computeIfAbsent(contributorId, ignored -> new CallerBudget()).consume(System.nanoTime());
            if (budgets.size() > 10000) budgets.pollFirstEntry();
        }
        return contributorId;
    }

    private <T> T read(HttpServletRequest request, Class<T> type) throws IOException {
        if (request.getQueryString() != null) throw new ContributorFailure.InvalidInput();
        byte[] body = request.getInputStream().readNBytes(4097);
        if (body.length > 4096) throw new ResponseStatusException(HttpStatus.valueOf(413));
        try {
            return mapper.readValue(body, type);
        } catch (JacksonException malformed) {
            throw new ContributorFailure.InvalidInput();
        }
    }
}
