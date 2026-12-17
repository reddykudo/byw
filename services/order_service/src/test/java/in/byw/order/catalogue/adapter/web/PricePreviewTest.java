package in.byw.order.catalogue.adapter.web;

import in.byw.order.catalogue.adapter.http.PaymentFeeClient;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import in.byw.order.catalogue.application.CatalogueItems;
import in.byw.order.catalogue.application.CatalogueEvents;
import in.byw.order.catalogue.application.PricePreviewService;
import in.byw.order.catalogue.domain.AppreciationItem;
import in.byw.order.api.ApiResponses;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Import(PricePreviewTest.Fixtures.class)
class PricePreviewTest {
    private static final String PATH = "/api/v1/orders/price-preview";
    private static final UUID ID = UUID.randomUUID();
    private static final String BODY = "{\"appreciationItemId\":\"" + ID + "\"}";
    private static final String KEY = "o".repeat(43);
    private static final String PAYMENT = """
            {"success":true,"code":"PAYMENT_FEE_ESTIMATED","message":"OK","errors":[],
             "requestId":"payment-id","timestamp":"2026-12-15T03:00:00Z",
             "data":{"appreciationAmountInPaise":10000,"estimatedGatewayFeeInPaise":205,
                     "estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"}}
            """;

    @TestConfiguration
    static class Fixtures {
        @Bean HttpClient client() { return mock(HttpClient.class); }
        @Bean CatalogueItems repository() { return mock(CatalogueItems.class); }

        @Bean PricePreviewController controller(HttpClient client, CatalogueItems repository,
                                                ApiResponses responses, JsonMapper mapper) {
            var payment = new PaymentFeeClient(client, mapper, URI.create("http://payment.test"), KEY);
            return new PricePreviewController(new PricePreviewService(repository, payment, mock(CatalogueEvents.class)), responses, mapper);
        }
    }

    @Autowired CatalogueItems repository;
    @Autowired HttpClient client;
    private MockMvc mvc;

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        reset(client, repository);
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
        when(repository.findActive(ID)).thenReturn(Optional.of(new AppreciationItem(ID, "Tea", "🍵", 10000)));
    }

    @SuppressWarnings("unchecked")
    private void respond(int status, String json) throws Exception {
        HttpResponse<byte[]> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Content-Type", List.of("application/json")),
                (name, value) -> true));
        when(response.body()).thenReturn(json.getBytes(StandardCharsets.UTF_8));
        when(client.send(any(), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }

    @Test
    void previewsActiveItemAndPropagatesTrustedIdentity() throws Exception {
        respond(200, PAYMENT);
        var response = mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("PRICE_PREVIEW_FETCHED"))
                .andExpect(jsonPath("$.data.name").value("Tea"))
                .andExpect(jsonPath("$.data.totalPayableInPaise").value(10242))
                .andReturn().getResponse();
        verify(repository).findActive(ID);
        verify(client).send(argThat((HttpRequest request) ->
                request.headers().firstValue("X-Request-ID").orElseThrow().equals(response.getHeader("X-Request-ID"))
                && request.headers().firstValue("X-Internal-API-Key").orElseThrow().equals(KEY)
                && request.uri().getPath().equals("/internal/v1/payments/fee-estimate")), any());
    }

    @Test
    void rejectsOversizedInvalidAndMissingItemsBeforePayment() throws Exception {
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(" ".repeat(1025)))
                .andExpect(status().is(413));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(repository);
        when(repository.findActive(ID)).thenReturn(Optional.empty());
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNotFound());
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"10242", "10000", "INR", "PAYMENT_FEE_ESTIMATED", "true"})
    void refusesContradictoryEstimates(String field) throws Exception {
        respond(200, PAYMENT.replace(field, field.equals("true") ? "false" : "0"));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isBadGateway());
    }

    @Test
    void mapsPaymentOutagesAndTimeouts() throws Exception {
        respond(503, "");
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isServiceUnavailable());
        verify(client, times(3)).send(any(), any());
        when(client.send(any(), any())).thenThrow(new HttpTimeoutException("timeout"));
        mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isGatewayTimeout());
    }
}
