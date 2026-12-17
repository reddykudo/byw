package in.byw.order.lifecycle.adapter.web;

import in.byw.order.api.ApiResponses;
import in.byw.order.lifecycle.application.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(OrderControllerTest.Fixtures.class)
class OrderControllerTest {
    @TestConfiguration
    static class Fixtures {
        @Bean OrderStatusService statusService() { return mock(OrderStatusService.class); }
        @Bean RetryService retryService() { return mock(RetryService.class); }
        @Bean OrderController controller(OrderStatusService status, RetryService retries, ApiResponses responses) {
            return new OrderController(status, retries, responses);
        }
    }

    @Autowired OrderStatusService service;
    @Autowired RetryService retries;
    private MockMvc mvc;
    private final UUID orderId = UUID.randomUUID();
    private final String path = "/api/v1/orders/" + orderId;

    @BeforeEach
    void start(@Autowired WebApplicationContext context) {
        reset(service, retries);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
    }

    @Test
    void invalidBodiesQueriesAndKeysNeverReachServices() throws Exception {
        mvc.perform(get(path + "?extra=true")).andExpect(status().isBadRequest());
        mvc.perform(get(path).content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/orders/123")).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/retry")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_IDEMPOTENCY_KEY"));
        mvc.perform(post(path + "/retry").header("Idempotency-Key", orderId, orderId)).andExpect(status().isBadRequest());
        mvc.perform(post(path + "/retry").content("a".repeat(4097))).andExpect(status().is(413));
        verifyNoInteractions(service, retries);
    }

    @Test
    void orderReadBudgetReturnsRetryAfterAndDoesNotBlockOtherOrders() throws Exception {
        when(service.fetch(any(), any(), any())).thenThrow(new OrderProblem(404, "ORDER_NOT_FOUND"));
        for (int i = 0; i < 5; i++) mvc.perform(get(path)).andExpect(status().isNotFound());
        mvc.perform(get(path)).andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(get("/api/v1/orders/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void processingIsAcceptedAndIncludesNoCheckout() throws Exception {
        when(retries.retry(eq(orderId), any(), any(), any())).thenReturn(new RetryService.Result(
                orderId, "CREATED", "PROCESSING", null, null, null, false, null, null, null));
        mvc.perform(post(path + "/retry").header("Idempotency-Key", UUID.randomUUID()))
                .andExpect(status().isAccepted()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("PAYMENT_RETRY_PROCESSING"))
                .andExpect(jsonPath("$.data.checkout").isEmpty());
    }
}
