package in.byw.payment.investigation;

import in.byw.payment.api.ApiResponse;
import in.byw.payment.api.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class InvestigationController {
    private final InvestigationService service;
    private final ApiResponses responses;

    InvestigationController(InvestigationService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/internal/v1/operator/payment-investigations/{orderId}")
    ApiResponse<InvestigationService.Report> report(HttpServletRequest request, @PathVariable UUID orderId) throws IOException {
        if (request.getQueryString() != null || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return responses.success("PAYMENT_INVESTIGATION_FETCHED","Payment investigation fetched.",service.investigate(orderId));
    }
}
