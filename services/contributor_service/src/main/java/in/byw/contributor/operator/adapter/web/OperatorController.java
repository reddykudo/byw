package in.byw.contributor.operator.adapter.web;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.operator.application.ContributorManagementService;
import in.byw.contributor.operator.application.ContributorManagementService.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox")
@RequestMapping("/internal/v1/operator")
class OperatorController {
    private final ContributorManagementService service;
    private final ApiResponses responses;
    private final JsonMapper mapper;

    OperatorController(ContributorManagementService service, ApiResponses responses, JsonMapper mapper) {
        this.service = service;
        this.responses = responses;
        this.mapper = mapper;
    }

    @GetMapping("/categories")
    ApiResponse<?> categories(HttpServletRequest request) throws IOException {
        checkRead(request, Set.of());
        return responses.success("CATEGORIES_FETCHED", "Categories fetched.", Map.of("categories", service.categories()));
    }

    @GetMapping("/contributors")
    ApiResponse<?> search(HttpServletRequest request, @RequestParam(defaultValue = "") String username,
                          @RequestParam(defaultValue = "0") int page) throws IOException {
        checkRead(request, Set.of("username", "page"));
        return responses.success("CONTRIBUTORS_FETCHED", "Contributors fetched.", service.search(username, page));
    }

    @GetMapping("/contributors/{id}")
    ApiResponse<?> details(@PathVariable UUID id, HttpServletRequest request) throws IOException {
        checkRead(request, Set.of());
        return responses.success("CONTRIBUTOR_FETCHED", "Contributor fetched.", service.details(id));
    }

    @PostMapping(path = "/contributors", consumes = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<?> create(@RequestAttribute("authenticatedOperatorId") String operator,
                          HttpServletRequest request) throws IOException {
        return responses.success("CONTRIBUTOR_CREATED", "Contributor created.",
                service.onboard(operator, read(request, Onboard.class)));
    }

    @PatchMapping(path = "/contributors/{id}", consumes = "application/json")
    ApiResponse<?> edit(@PathVariable UUID id, @RequestAttribute("authenticatedOperatorId") String operator,
                        HttpServletRequest request) throws IOException {
        return responses.success("CONTRIBUTOR_UPDATED", "Contributor updated.",
                service.edit(operator, id, read(request, Edit.class)));
    }

    @PatchMapping(path = "/contributors/{id}/status", consumes = "application/json")
    ApiResponse<?> status(@PathVariable UUID id, @RequestAttribute("authenticatedOperatorId") String operator,
                          HttpServletRequest request) throws IOException {
        return responses.success("CONTRIBUTOR_STATUS_UPDATED", "Contributor status updated.",
                service.changeStatus(operator, id, read(request, Status.class)));
    }

    @PostMapping(path = "/contributors/{id}/password-reset", consumes = "application/json")
    ApiResponse<?> reset(@PathVariable UUID id, @RequestAttribute("authenticatedOperatorId") String operator,
                         HttpServletRequest request) throws IOException {
        return responses.success("CONTRIBUTOR_PASSWORD_RESET", "Contributor password reset.",
                service.reset(operator, id, read(request, Reset.class)));
    }

    private void checkRead(HttpServletRequest request, Set<String> allowed) throws IOException {
        if (request.getInputStream().read() != -1 || request.getParameterMap().entrySet().stream()
                .anyMatch(entry -> !allowed.contains(entry.getKey()) || entry.getValue().length != 1)) {
            throw new ContributorFailure.InvalidInput();
        }
    }

    private <T> T read(HttpServletRequest request, Class<T> type) throws IOException {
        int limit = type == Onboard.class ? 7 * 1024 * 1024 : 4096;
        if (request.getQueryString() != null || request.getContentLengthLong() > limit) {
            throw new ContributorFailure.InvalidInput();
        }
        byte[] bytes = request.getInputStream().readNBytes(limit + 1);
        if (bytes.length > limit) throw new ContributorFailure.InvalidInput();
        try {
            T input = mapper.readValue(bytes, type);
            if (input == null) throw new ContributorFailure.InvalidInput();
            return input;
        } catch (JacksonException invalid) {
            throw new ContributorFailure.InvalidInput();
        }
    }
}
