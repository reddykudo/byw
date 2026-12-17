package in.byw.order.history.adapter.web;

import in.byw.order.api.ApiResponses;
import in.byw.order.history.application.HistoryReader;
import in.byw.order.history.application.HistoryService;
import in.byw.order.history.domain.HistoryPosition;
import in.byw.order.privacy.FieldMac;
import in.byw.order.privacy.HistoryCursor;
import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "CONTRIBUTOR_TO_ORDER_KEY=ccccccccccccccccccccccccccccccccccccccccccc",
        "PAYMENT_TO_ORDER_KEY=ppppppppppppppppppppppppppppppppppppppppppp"})
@Import(HistoryControllerTest.Fixtures.class)
class HistoryControllerTest {
    private static final String HEADER = "X-Internal-API-Key";
    private static final String KEY = "c".repeat(43);
    private final UUID owner = UUID.randomUUID();
    private final String path = "/internal/v1/contributors/" + owner + "/transactions";
    @Autowired HistoryService service;
    @Autowired JsonMapper mapper;
    private MockMvc mvc;

    @TestConfiguration
    static class Fixtures {
        @Bean HistoryService historyService() { return mock(HistoryService.class); }
        @Bean HistoryController controller(HistoryService service, JsonMapper mapper, ApiResponses responses) {
            return new HistoryController(service, new HistoryCursor(new FieldMac(new byte[32]), mapper), responses);
        }
    }

    @BeforeEach
    void setup(@Autowired WebApplicationContext context) {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(context.getBean("requestIdFilter", Filter.class)).build();
    }

    @Test
    void rejectsWrongCallerUnexpectedInputAndInvalidCursorBeforeRead() throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(get(path).header(HEADER, "p".repeat(43))).andExpect(status().isForbidden());
        for (String invalid : List.of("limit=0", "limit=101", "limit=1&limit=2", "unknown=1", "cursor=bad")) {
            mvc.perform(get(path + "?" + invalid).header(HEADER, KEY)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(path).header(HEADER, KEY).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get(path + "/" + UUID.randomUUID() + "?limit=2").header(HEADER, KEY)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void cursorRoundTripIsBoundToOwnerAndRequestIdPropagates() throws Exception {
        var boundary = new HistoryPosition(Instant.parse("2026-12-17T00:00:00.000001Z"), UUID.randomUUID());
        when(service.list(eq(owner), eq(20), isNull(), any())).thenReturn(new HistoryService.Page(List.of(), boundary));
        String correlation = UUID.randomUUID().toString();
        var response = mvc.perform(get(path).header(HEADER, KEY).header("X-Request-ID", correlation))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("TRANSACTIONS_FETCHED"))
                .andExpect(jsonPath("$.requestId").value(correlation)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse();
        String cursor = mapper.readTree(response.getContentAsByteArray()).get("data").get("pagination").get("nextCursor").asString();
        assertFalse(cursor.isBlank());
        mvc.perform(get(path.replace(owner.toString(), UUID.randomUUID().toString())).header(HEADER, KEY).param("cursor", cursor))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_CURSOR"));
        when(service.list(eq(owner), eq(20), eq(boundary), any())).thenReturn(new HistoryService.Page(List.of(), null));
        mvc.perform(get(path).header(HEADER, KEY).param("cursor", cursor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pagination.hasMore").value(false));
    }

    @Test
    void missingDetailIsGenericAndDatabaseFailureIsRetryable() throws Exception {
        when(service.detail(any(), any(), any())).thenThrow(new HistoryService.NotFound()).thenThrow(new HistoryReader.Unavailable());
        String detail = path + "/" + UUID.randomUUID();
        mvc.perform(get(detail).header(HEADER, KEY)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSACTION_NOT_FOUND"));
        mvc.perform(get(detail).header(HEADER, KEY)).andExpect(status().isServiceUnavailable());
    }
}
