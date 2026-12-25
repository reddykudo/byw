package in.byw.order.catalogue.adapter.web;

import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import in.byw.order.catalogue.application.PricingService;
import in.byw.order.catalogue.application.PricingService.*;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox")
@RequestMapping("/internal/v1/operator")
class PricingController {
    private final PricingService service;
    private final ApiResponses responses;
    private final JsonMapper mapper;

    PricingController(PricingService service, ApiResponses responses, JsonMapper mapper) {
        this.service = service;
        this.responses = responses;
        this.mapper = mapper;
    }

    @GetMapping("/pricing")
    ApiResponse<Pricing> pricing(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null || request.getInputStream().read() != -1) throw new Invalid();
        return responses.success("PRICING_FETCHED","Pricing fetched.",service.read());
    }

    @PostMapping(path="/items", consumes="application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<Change> create(HttpServletRequest request) throws IOException {
        return responses.success("APPRECIATION_ITEM_CREATED","Item created.",
                service.save(null, read(request, ItemInput.class)));
    }

    @PatchMapping(path="/items/{itemId}", consumes="application/json")
    ApiResponse<Change> edit(@PathVariable UUID itemId, HttpServletRequest request) throws IOException {
        return responses.success("APPRECIATION_ITEM_UPDATED","Item updated.",
                service.save(itemId, read(request, ItemInput.class)));
    }

    @PostMapping(path="/commissions", consumes="application/json")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<Change> commission(HttpServletRequest request) throws IOException {
        return responses.success("COMMISSION_CREATED","Commission updated.",
                service.replace(read(request, RateInput.class)));
    }

    private <T> T read(HttpServletRequest request, Class<T> type) throws IOException {
        if (request.getQueryString() != null) throw new Invalid();
        byte[] body = request.getInputStream().readNBytes(4097);
        if (body.length > 4096) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        try {
            return mapper.readValue(body,type);
        } catch (JacksonException invalid) {
            throw new Invalid();
        }
    }
}
