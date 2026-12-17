package in.byw.payment.api;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;

import in.byw.payment.creation.PaymentOrderRequest;
import in.byw.payment.provider.PaymentProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@EnabledIfSystemProperty(named = "razorpay.test.create", matches = "true")
@EnabledIfEnvironmentVariable(named = "PAYMENT_TEST_CLUSTER", matches = "disposable-ci")
@ActiveProfiles({"sandbox", "razorpay-test"})
@SpringBootTest(properties = {
        "spring.datasource.url=${PAYMENT_TEST_JDBC_URL}",
        "spring.datasource.password=${PAYMENT_TEST_PASSWORD}",
        "ORDER_TO_PAYMENT_KEY=order_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "CONTRIBUTOR_TO_PAYMENT_KEY=contributor_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "GATEWAY_FEE_BPS=200", "GATEWAY_TAX_BPS=1800"
})
class RazorpayOrderIT {
    @Autowired WebApplicationContext context;
    @Autowired RequestIdFilter filter;
    @Autowired JsonMapper mapper;
    @Autowired PaymentProvider provider;
    @Autowired DataSource database;

    @Test
    void createsOneUnpaidTestOrderAndPreservesItsAccount() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filter).build();
        var pricing = new PaymentOrderRequest.Pricing(10000, 100, 9900, 205, 37, 10242, "INR");
        var request = new PaymentOrderRequest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                pricing, Instant.now().plusSeconds(1800));

        var response = submit(mvc, request);
        assertEquals(201, response.getStatus(), "Check the reservation before any further provider create");
        var envelope = mapper.readTree(response.getContentAsByteArray());
        assertEquals("PAYMENT_ORDER_CREATED", envelope.path("code").asString());
        var data = envelope.path("data");
        assertEquals(request.orderId().toString(), data.path("orderId").asString());
        assertFalse(response.getContentAsString().contains(request.paymentAccountId().toString()));
        String providerId = data.path("checkout").path("providerOrderId").asString();
        var order = provider.fetchOrder(providerId, new RequestDeadline(Duration.ofSeconds(15)));
        assertTrue(order.matches(new PaymentProvider.OrderRequest(request.orderId(), 10242, "INR")));
        assertTrue(provider.listOrderPayments(providerId, new RequestDeadline(Duration.ofSeconds(15))).isEmpty());

        var changed = new PaymentOrderRequest(request.orderId(), request.contributorId(),
                UUID.randomUUID(), pricing, request.expiresAt());
        assertEquals(409, submit(mvc, changed).getStatus());
        try (var connection = database.getConnection();
             var query = connection.prepareStatement("""
                     SELECT payment_account_id, provider_order_id, status, creation_attempt_count
                     FROM payment_orders WHERE order_id = ?
                     """)) {
            query.setObject(1, request.orderId());
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertEquals(request.paymentAccountId(), rows.getObject(1));
                assertEquals(providerId, rows.getString(2));
                assertEquals("CREATED", rows.getString(3));
                assertEquals(1, rows.getInt(4));
                assertFalse(rows.next());
            }
        }
    }

    private MockHttpServletResponse submit(MockMvc mvc, PaymentOrderRequest request) throws Exception {
        return mvc.perform(post("/internal/v1/payments/orders")
                .header("X-Internal-API-Key", context.getEnvironment().getRequiredProperty("ORDER_TO_PAYMENT_KEY"))
                .header("X-Request-ID", UUID.randomUUID().toString())
                .header("Idempotency-Key", request.orderId().toString())
                .contentType("application/json").content(mapper.writeValueAsBytes(request)))
                .andReturn().getResponse();
    }
}
