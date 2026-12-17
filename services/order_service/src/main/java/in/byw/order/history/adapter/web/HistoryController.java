package in.byw.order.history.adapter.web;

import in.byw.order.api.ApiResponse;
import in.byw.order.api.ApiResponses;
import in.byw.order.api.RequestDeadline;
import in.byw.order.history.application.HistoryService;
import in.byw.order.history.domain.HistoryPosition;
import in.byw.order.privacy.HistoryCursor;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
public class HistoryController {
    private static final Logger logger = LoggerFactory.getLogger(HistoryController.class);
    private static final String PATH = "/internal/v1/contributors/{contributorId}/transactions";
    private final HistoryService service;
    private final HistoryCursor cursors;
    private final ApiResponses responses;

    HistoryController(HistoryService service, HistoryCursor cursors, ApiResponses responses) {
        this.service = service;
        this.cursors = cursors;
        this.responses = responses;
    }

    public static final class InvalidCursor extends RuntimeException {}
    record Pagination(int limit, boolean hasMore, String nextCursor) {}
    record Page(List<HistoryService.Transaction> transactions, Pagination pagination) {}

    @GetMapping(PATH)
    ApiResponse<Page> list(@PathVariable UUID contributorId, HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "list")
                .addKeyValue("step", "validateHistoryQuery").log("order_step");
        if (request.getInputStream().read() != -1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        for (var parameter : request.getParameterMap().entrySet()) {
            String name = parameter.getKey();
            if (!(name.equals("limit") || name.equals("cursor")) || parameter.getValue().length != 1) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        }
        String value = request.getParameter("limit");
        if (value != null && !value.matches("[1-9][0-9]?|100")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        int limit = value == null ? 20 : Integer.parseInt(value);
        HistoryPosition before = decode(contributorId, request.getParameter("cursor"));
        var page = service.list(contributorId, limit, before, RequestDeadline.from(request));
        var next = page.next();
        String cursor = next == null ? null : cursors.encode(contributorId,
                new HistoryCursor.Position(next.completedAt(), next.orderId()));
        var data = new Page(page.transactions(), new Pagination(limit, cursor != null, cursor));
        return responses.success("TRANSACTIONS_FETCHED", "Transactions fetched.", data);
    }

    @GetMapping(PATH + "/{orderId}")
    ApiResponse<HistoryService.Transaction> detail(@PathVariable UUID contributorId, @PathVariable UUID orderId,
                                                   HttpServletRequest request) throws IOException {
        logger.atDebug().addKeyValue("layer", "web").addKeyValue("operation", "detail")
                .addKeyValue("step", "validateHistoryRequest").log("order_step");
        if (request.getQueryString() != null || request.getInputStream().read() != -1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        var transaction = service.detail(contributorId, orderId, RequestDeadline.from(request));
        return responses.success("TRANSACTION_FETCHED", "Transaction fetched.", transaction);
    }

    private HistoryPosition decode(UUID contributorId, String value) {
        if (value == null) return null;
        try {
            var position = cursors.decode(contributorId, value);
            return new HistoryPosition(position.completedAt(), position.orderId());
        } catch (IllegalArgumentException invalid) {
            throw new InvalidCursor();
        }
    }
}
