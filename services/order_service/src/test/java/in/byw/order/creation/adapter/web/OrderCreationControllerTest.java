package in.byw.order.creation.adapter.web;

import in.byw.order.api.ApiResponses;
import in.byw.order.creation.application.CreationFailure;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import in.byw.order.catalogue.application.PricePreviewService;
import in.byw.order.creation.application.OrderCreationService;
import in.byw.order.creation.application.OrderStore;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(OrderCreationControllerTest.Fixtures.class)
class OrderCreationControllerTest {
    private static final String BODY = """
            {"username":"creator01","appreciationItemId":"550e8400-e29b-41d4-a716-446655440001",
            "confirmedPricing":{"priceInPaise":10000,"estimatedGatewayFeeInPaise":205,
            "estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"}}
            """;
    private static final String HEADER = "Idempotency-Key";
    private final UUID key = UUID.randomUUID();
    @Autowired OrderCreationService service;
    private MockMvc mvc;

    @TestConfiguration
    static class Fixtures {
        @Bean OrderCreationService service() {
            return mock(OrderCreationService.class);
        }

        @Bean OrderCreationController controller(OrderCreationService service, ApiResponses responses, JsonMapper mapper) {
            return new OrderCreationController(service, responses, mapper);
        }
    }

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        reset(service);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
    }

    private MockHttpServletRequestBuilder request(String body) {
        return post("/api/v1/orders").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void rejectsMalformedRequestsBeforeReservation() throws Exception {
        mvc.perform(request(BODY)).andExpect(status().isBadRequest());
        mvc.perform(request(BODY).header(HEADER, " " + key)).andExpect(status().isBadRequest());
        mvc.perform(request(BODY).header(HEADER, key, key)).andExpect(status().isBadRequest());
        mvc.perform(request(BODY).header(HEADER, key).queryParam("override", "1")).andExpect(status().isBadRequest());
        mvc.perform(request(" ".repeat(4097)).header(HEADER, key)).andExpect(status().is(413));
        mvc.perform(request(BODY.replace("10242", "10241")).header(HEADER, key)).andExpect(status().isBadRequest());
        mvc.perform(request(BODY.replace("creator01", "x")).header(HEADER, key)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void duplicateUsesSafeMetadataAndNoCheckout() throws Exception {
        UUID orderId = UUID.randomUUID();
        var reservation = new OrderStore.Reservation(UUID.randomUUID(), orderId, "PROCESSING", true);
        when(service.create(eq(key), any(), any(), any())).thenThrow(new OrderCreationService.Duplicate(reservation));
        mvc.perform(request(BODY).header(HEADER, key)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_ALREADY_USED"))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.metadata.orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.metadata.checkout").doesNotExist());
    }

    @Test
    void changedPriceReturnsNewPreview() throws Exception {
        var preview = new PricePreviewService.Preview(UUID.randomUUID(), "Tea", "🍵", 9900, 205, 37, 10142, "INR");
        when(service.create(eq(key), any(), any(), any())).thenThrow(new OrderCreationService.Changed(preview));
        mvc.perform(request(BODY).header(HEADER, key)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PRICE_CHANGED"))
                .andExpect(jsonPath("$.metadata.preview.totalPayableInPaise").value(10142));
    }

    @ParameterizedTest
    @CsvSource({"CONTRIBUTOR_NOT_FOUND,404", "NOT_FOUND,404", "CONFLICT,409", "INVALID_RESPONSE,502", "UNAVAILABLE,503", "TIMEOUT,504"})
    void mapsApplicationFailuresAtHttpBoundary(CreationFailure.Reason reason, int statusCode) throws Exception {
        when(service.create(eq(key), any(), any(), any())).thenThrow(new CreationFailure(reason));
        mvc.perform(request(BODY).header(HEADER, key.toString())).andExpect(status().is(statusCode));
    }
}
