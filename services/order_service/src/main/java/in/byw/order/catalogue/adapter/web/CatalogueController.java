package in.byw.order.catalogue.adapter.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import in.byw.order.catalogue.application.CatalogueService;
import java.io.IOException;
import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class CatalogueController {
    private static final Logger logger = LoggerFactory.getLogger(CatalogueController.class);
    private final CatalogueService service;
    private final ApiResponses responses;

    CatalogueController(CatalogueService service, ApiResponses responses) {
        this.service = service;
        this.responses = responses;
    }

    @GetMapping("/api/v1/appreciation-items")
    ApiResponse<CatalogueService.Catalogue> catalogue(HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "catalogue")
                .addKeyValue("step", "validateRequest").log("order_step");
        if (request.getQueryString() != null || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var catalogue = service.catalogue();
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "catalogue")
                .addKeyValue("step", "buildResponse").log("order_step");
        return responses.success("APPRECIATION_ITEMS_FETCHED", "Appreciation items fetched.", catalogue);
    }
}
