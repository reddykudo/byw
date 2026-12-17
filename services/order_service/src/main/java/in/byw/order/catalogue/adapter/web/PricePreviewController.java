package in.byw.order.catalogue.adapter.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.catalogue.application.PricePreviewService;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import in.byw.order.api.RequestDeadline;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@Profile("sandbox")
class PricePreviewController {
    private static final Logger logger = LoggerFactory.getLogger(PricePreviewController.class);
    private final PricePreviewService service;
    private final ApiResponses responses;
    private final JsonMapper mapper;

    PricePreviewController(PricePreviewService service, ApiResponses responses, JsonMapper mapper) {
        this.service = service;
        this.responses = responses;
        this.mapper = mapper;
    }

    record PreviewRequest(UUID appreciationItemId) {}

    @PostMapping(path = "/api/v1/orders/price-preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    ApiResponse<PricePreviewService.Preview> preview(HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "pricePreview")
                .addKeyValue("step", "validateRequest").log("order_step");
        var deadline = new RequestDeadline(Duration.ofSeconds(10));
        if (request.getQueryString() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "pricePreview")
                .addKeyValue("step", "readBody").log("order_step");
        byte[] bytes = request.getInputStream().readNBytes(1025);
        if (bytes.length > 1024) {
            throw new ResponseStatusException(HttpStatus.valueOf(413));
        }
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "pricePreview")
                .addKeyValue("step", "decodeBody").log("order_step");
        PreviewRequest body;
        try {
            body = mapper.readValue(bytes, PreviewRequest.class);
        } catch (JacksonException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (body == null || body.appreciationItemId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String requestId = (String) request.getAttribute("X-Request-ID");
        var preview = service.preview(body.appreciationItemId(), requestId, deadline);
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "pricePreview")
                .addKeyValue("step", "buildResponse").log("order_step");
        return responses.success("PRICE_PREVIEW_FETCHED", "Price preview fetched.", preview);
    }
}
