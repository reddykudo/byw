package in.byw.order.investigation;

import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class TransactionController {
    private final TransactionService service;
    private final ApiResponses responses;

    TransactionController(TransactionService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/internal/v1/operator/transactions")
    ApiResponse<TransactionService.Page> search(HttpServletRequest request,
            @RequestParam(required=false) UUID orderId, @RequestParam(required=false) UUID contributorId,
            @RequestParam(defaultValue="ALL") String status, @RequestParam(defaultValue="1") String page) throws IOException {
        var parameters = request.getParameterMap();
        if (request.getInputStream().read() != -1 || !Set.of("orderId","contributorId","status","page").containsAll(parameters.keySet())
                || parameters.values().stream().anyMatch(values -> values.length != 1 || values[0].isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return responses.success("TRANSACTIONS_FETCHED","Transactions fetched.",service.search(orderId,contributorId,status,page));
    }
}
