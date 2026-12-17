package in.byw.payment.pricing;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"GATEWAY_FEE_BPS=200", "GATEWAY_TAX_BPS=1800"})
class FeeControllerTest {
    private static final String PATH = "/internal/v1/payments/fee-estimate";
    private static final String KEY = "X-Internal-API-Key";
    private static final String ORDER = "o".repeat(43);
    private static final String CONTRIBUTOR = "c".repeat(43);
    private static final String BODY = """
            {"appreciationAmountInPaise":10000,"currency":"INR"}
            """;
    private MockMvc mvc;

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry registry) {
        registry.add("ORDER_TO_PAYMENT_KEY", () -> ORDER);
        registry.add("CONTRIBUTOR_TO_PAYMENT_KEY", () -> CONTRIBUTOR);
    }

    @BeforeEach
    void setUp(@Autowired WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter", jakarta.servlet.Filter.class)).build();
    }

    private MockHttpServletRequestBuilder request(String body) {
        return post(PATH).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    @Test
    void onlyOrderMayObtainAnEstimate() throws Exception {
        mvc.perform(request(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(request(BODY).header(KEY, ORDER, ORDER)).andExpect(status().isUnauthorized());
        mvc.perform(request(BODY).header(KEY, CONTRIBUTOR)).andExpect(status().isForbidden());
        mvc.perform(request(BODY).header(KEY, ORDER))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("PAYMENT_FEE_ESTIMATED"))
                .andExpect(jsonPath("$.data.appreciationAmountInPaise").value(10000))
                .andExpect(jsonPath("$.data.estimatedGatewayFeeInPaise").value(205))
                .andExpect(jsonPath("$.data.estimatedGatewayTaxInPaise").value(37))
                .andExpect(jsonPath("$.data.totalPayableInPaise").value(10242))
                .andExpect(jsonPath("$.data.currency").value("INR"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-100", "1", "123.00", "9223372036854775800", "null", "\"100\""})
    void rejectsInvalidAmounts(String amount) throws Exception {
        mvc.perform(request(BODY.replace("10000", amount)).header(KEY, ORDER))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void rejectsOtherCurrenciesAndQueryParameters() throws Exception {
        mvc.perform(request(BODY.replace("INR", "USD")).header(KEY, ORDER)).andExpect(status().isBadRequest());
        mvc.perform(request(BODY).header(KEY, ORDER).queryParam("fee", "0")).andExpect(status().isBadRequest());
    }
}
