package in.byw.payment.api;

import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import in.byw.payment.provider.PaymentProvider.PaymentStatus;
import in.byw.payment.attempt.PaymentEvidenceWriter;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@ActiveProfiles({"sandbox","razorpay-test"})
@EnabledIfEnvironmentVariable(named="PAYMENT_TEST_CLUSTER", matches="disposable-ci")
@SpringBootTest(properties={
        "spring.datasource.url=${PAYMENT_TEST_JDBC_URL}", "spring.datasource.password=${PAYMENT_TEST_PASSWORD}",
        "ORDER_TO_PAYMENT_KEY=order_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "CONTRIBUTOR_TO_PAYMENT_KEY=contributor_fixture_abcdefghijklmnopqrstuvwxyz123456",
        "RAZORPAY_KEY_ID=rzp_test_fixture","RAZORPAY_KEY_SECRET=fixture","PAYMENT_WORKER_START_DELAY=1h"
})
class FinancialSummaryIT {
    private static final String KEY = "contributor_fixture_abcdefghijklmnopqrstuvwxyz123456";
    private static final String HEADER = "X-Internal-API-Key";
    private static final Instant START = Instant.parse("2020-01-31T18:30:00Z");
    private static final Instant END = Instant.parse("2020-02-29T18:30:00Z");
    private final UUID contributorId = UUID.randomUUID();
    private final String base = "/internal/v1/contributors/" + contributorId;
    private final String dashboard = base + "/financial-summary";
    private final String batch = base + "/transactions/financial-summary";
    @Autowired DataSource database;
    @Autowired WebApplicationContext context;
    @Autowired RequestIdFilter filter;
    @Autowired JsonMapper mapper;
    @Autowired PaymentEvidenceWriter handler;
    private MockMvc mvc;

    @BeforeEach void setup() {
        mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(filter).build();
    }

    private UUID capture(UUID owner, Instant time, boolean extra) throws SQLException {
        UUID id = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        String providerId = "order_" + id.toString().replace("-", "");
        try (var connection = database.getConnection(); var insert = connection.prepareStatement("""
                INSERT INTO payment_orders(id,order_id,contributor_id,payment_account_id,provider,provider_order_id,
                    status,amount_in_paise,appreciation_amount_in_paise,commission_amount_in_paise,
                    contributor_entitlement_in_paise,estimated_gateway_fee_in_paise,estimated_gateway_tax_in_paise,
                    created_at,expires_at,payment_revision)
                VALUES (?,?,?,gen_random_uuid(),'RAZORPAY',?,'CREATED',10242,10000,1000,9000,205,37,?,?,2)
                """)) {
            connection.setAutoCommit(false);
            insert.setObject(1,id);
            insert.setObject(2,orderId);
            insert.setObject(3,owner);
            insert.setString(4,providerId);
            insert.setTimestamp(5,Timestamp.from(time.minusSeconds(60)));
            insert.setTimestamp(6,Timestamp.from(time.plusSeconds(600)));
            insert.executeUpdate();
            for (int index=0; index<(extra ? 2 : 1); index++) {
                var payment = new PaymentEvidence("pay_" + providerId.substring(6) + index, providerId,
                        10242,"INR",PaymentStatus.CAPTURED,time);
                handler.apply(connection,id,payment,"summaryFixture","WEBHOOK");
            }
            connection.commit();
        }
        return orderId;
    }

    private void adjust(UUID orderId, String type, long commission, long entitlement) throws SQLException {
        String sql = """
                WITH adjustment AS (
                    INSERT INTO financial_transactions(id,payment_attempt_id,order_id,transaction_key,
                        transaction_type,related_transaction_id,transaction_source)
                    SELECT gen_random_uuid(),payment_attempt_id,order_id,gen_random_uuid()::text,?,id,'OPERATOR'
                    FROM financial_transactions WHERE order_id=? AND transaction_type='PAYMENT_CAPTURE' RETURNING id
                )
                INSERT INTO financial_entries(id,financial_transaction_id,entry_type,amount_in_minor_units,currency)
                SELECT gen_random_uuid(),id,component,amount,'INR' FROM adjustment CROSS JOIN
                    (VALUES ('PLATFORM_COMMISSION',?::bigint),('CONTRIBUTOR_ENTITLEMENT',?::bigint)) entries(component,amount)
                """;
        try (var connection = database.getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setString(1,type);
            statement.setObject(2,orderId);
            statement.setLong(3,commission);
            statement.setLong(4,entitlement);
            assertEquals(2,statement.executeUpdate());
        }
    }

    private JsonNode getTotals(String query, int expected) throws Exception {
        var response = mvc.perform(get(dashboard+query).header(HEADER,KEY)).andReturn().getResponse();
        assertEquals(expected,response.getStatus());
        assertEquals("no-store",response.getHeader("Cache-Control"));
        var envelope = mapper.readTree(response.getContentAsByteArray());
        if (expected==200) assertEquals("FINANCIAL_SUMMARY_FETCHED",envelope.path("code").asString());
        return envelope.path("data");
    }

    private JsonNode postBatch(String body, int expected) throws Exception {
        var response = mvc.perform(post(batch).header(HEADER,KEY).contentType("application/json").content(body))
                .andReturn().getResponse();
        assertEquals(expected,response.getStatus());
        var envelope = mapper.readTree(response.getContentAsByteArray());
        if (expected==200) assertEquals("TRANSACTION_FINANCIAL_SUMMARY_FETCHED",envelope.path("code").asString());
        else assertTrue(envelope.path("data").isNull());
        return envelope.path("data");
    }

    private String ids(UUID... orders) {
        return mapper.writeValueAsString(java.util.Map.of("orderIds", orders));
    }

    @Test void countsOriginalCaptureOnceAndAppliesLaterSignedAdjustments() throws Exception {
        assertEquals(0,getTotals("",200).path("transactionCount").longValue());
        UUID first = capture(contributorId,START,true);
        UUID second = capture(contributorId,END,false);
        adjust(first,"REFUND",-1000,-9000);
        adjust(first,"CHARGEBACK",0,-500);
        adjust(first,"FINANCIAL_CORRECTION",100,50);
        JsonNode totals = getTotals("?periodStart="+START+"&periodEnd="+END,200);
        assertEquals(1,totals.path("transactionCount").longValue());
        assertEquals(-350,totals.path("grossAppreciationInPaise").longValue());
        assertEquals(100,totals.path("platformCommissionInPaise").longValue());
        assertEquals(-450,totals.path("netEarningsInPaise").longValue());
        var lifetime = getTotals("",200);
        assertEquals(2,lifetime.path("transactionCount").longValue());
        assertEquals(9650,lifetime.path("grossAppreciationInPaise").longValue());
        var data = postBatch(ids(second,first),200);
        assertEquals("INR",data.path("currency").asString());
        assertEquals(second.toString(),data.at("/transactions/0/orderId").asString());
        assertEquals(9000,data.at("/transactions/0/netEarningsInPaise").longValue());
        assertEquals(-350,data.at("/transactions/1/grossAppreciationInPaise").longValue());
        assertEquals(4,data.at("/transactions/0").size());
    }

    @Test void neverExposesAnotherOwnerOrReturnsPartialRows() throws Exception {
        UUID own = capture(contributorId,START,false);
        UUID foreign = capture(UUID.randomUUID(),START,false);
        postBatch(ids(own,foreign),404);
        postBatch(ids(own,UUID.randomUUID()),404);
        assertEquals(1,getTotals("",200).path("transactionCount").longValue());
        assertEquals(401,mvc.perform(get(dashboard)).andReturn().getResponse().getStatus());
        assertEquals(403,mvc.perform(get(dashboard).header(HEADER,"order_fixture_abcdefghijklmnopqrstuvwxyz123456"))
                .andReturn().getResponse().getStatus());
    }

    @Test void refusesInvalidRangesAndMalformedOrDuplicateBatches() throws Exception {
        UUID id = UUID.randomUUID();
        postBatch(ids(id,id),400);
        postBatch(ids(),400);
        postBatch(ids(IntStream.range(0,101).mapToObj(index -> UUID.randomUUID()).toArray(UUID[]::new)),400);
        postBatch(" ".repeat(8193),413);
        for (String invalid : List.of("{}", "null", "{\"orderIds\":[null]}", "{\"orderIds\":[\"bad\"]}",
                "{\"orderIds\":[],\"orderIds\":[]}", "{\"orderIds\":[],\"extra\":true}")) postBatch(invalid,400);
        for (String query : List.of("?periodStart="+START,"?extra=1","?periodStart="+END+"&periodEnd="+START,
                "?periodStart="+START+"&periodStart="+START+"&periodEnd="+END,"?periodStart=invalid&periodEnd="+END)) {
            getTotals(query,400);
        }
        assertEquals(400,mvc.perform(get(dashboard).header(HEADER,KEY).content("x")).andReturn().getResponse().getStatus());
    }

    @Test void rejectsOverflowInsteadOfReturningWrappedMoney() throws Exception {
        UUID id = capture(contributorId,START,false);
        adjust(id,"FINANCIAL_CORRECTION",Long.MAX_VALUE-1000,0);
        postBatch(ids(id),500);
        getTotals("",500);
    }
}
