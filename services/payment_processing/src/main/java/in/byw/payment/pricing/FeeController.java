package in.byw.payment.pricing;

import in.byw.payment.api.ApiResponse;
import in.byw.payment.api.ApiResponses;
import in.byw.payment.api.RequestDeadline;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class FeeController {
    private final FeeCalculator calculator;
    private final ApiResponses responses;

    FeeController(FeeCalculator calculator, ApiResponses responses) {
        this.calculator = calculator;
        this.responses = responses;
    }

    record FeeRequest(long appreciationAmountInPaise, String currency) {}

    @PostMapping(path = "/internal/v1/payments/fee-estimate", consumes = MediaType.APPLICATION_JSON_VALUE)
    ApiResponse<FeeCalculator.Estimate> estimate(@RequestBody FeeRequest body, HttpServletRequest request) {
        if (request.getQueryString() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        RequestDeadline deadline = RequestDeadline.from(request);
        deadline.remaining();
        FeeCalculator.Estimate estimate;
        try {
            estimate = calculator.estimate(body.appreciationAmountInPaise(), body.currency());
        } catch (IllegalArgumentException | ArithmeticException invalidAmount) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        deadline.remaining();
        return responses.success("PAYMENT_FEE_ESTIMATED", "Payment fee estimated.", estimate);
    }
}
