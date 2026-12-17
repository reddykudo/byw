package in.byw.contributor.history;

import jakarta.servlet.Filter;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

// Uses the single successful order from OrderPaymentIT and two loopback HTTP services.
@EnabledIfEnvironmentVariable(named="HISTORY_TEST_CLUSTER", matches="disposable-ci")
@SpringBootTest(properties={"management.server.port=0"})
@ActiveProfiles("sandbox")
class FinancialHistoryIT {
    @Autowired WebApplicationContext context;
    @Value("${CONTRIBUTOR_DB_URL}") String url;

    @Test void sessionOwnerReceivesConsistentDashboardListAndDetail() throws Exception {
        assertEquals("disposable-ci",System.getenv("CONTRIBUTOR_TEST_CLUSTER"));
        UUID contributorId = UUID.fromString(System.getenv("HISTORY_TEST_CONTRIBUTOR_ID"));
        UUID orderId = UUID.fromString(System.getenv("HISTORY_TEST_ORDER_ID"));
        var database = new JdbcTemplate(new DriverManagerDataSource(url,"contributor_migration",
                System.getenv("CONTRIBUTOR_MIGRATION_PASSWORD")));
        var mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("requestIdFilter",Filter.class)).build();
        var session = session(database,contributorId);
        String base = "/api/v1/contributors/me/";
        mvc.perform(get(base+"dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(get(base+"dashboard").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lifetime.transactionCount").value(1))
                .andExpect(jsonPath("$.data.lifetime.grossAppreciationInPaise").value(10000))
                .andExpect(jsonPath("$.data.currentMonth.netEarningsInPaise").value(9000));
        mvc.perform(get(base+"transactions").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transactions[0].orderId").value(orderId.toString()))
                .andExpect(jsonPath("$.data.transactions[0].financials.netEarningsInPaise").value(9000));
        mvc.perform(get(base+"transactions/"+orderId).session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.financials.platformCommissionInPaise").value(1000))
                .andExpect(jsonPath("$.data.appreciator.anonymous").value(true))
                .andExpect(jsonPath("$.data.paymentAccountId").doesNotExist());
        var other = session(database,UUID.randomUUID());
        mvc.perform(get(base+"transactions/"+orderId).session(other)).andExpect(status().isNotFound());
        mvc.perform(get(base+"dashboard").session(other)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lifetime.transactionCount").value(0));
    }

    private MockHttpSession session(JdbcTemplate database, UUID owner) {
        database.update("""
                INSERT INTO contributors(id,username,full_name,category_id,status,
                    email_encrypted,email_lookup_hash,primary_phone_encrypted,primary_phone_lookup_hash)
                SELECT ?,?,'History Fixture',id,'ACTIVE','x',sha256(uuid_send(gen_random_uuid())),
                    'y',sha256(uuid_send(gen_random_uuid())) FROM contributor_categories LIMIT 1
                """,owner,"user"+owner.toString().substring(0,8));
        database.update("INSERT INTO contributor_credentials(id,contributor_id,password_hash) VALUES(gen_random_uuid(),?,'disabled')",owner);
        var session = new MockHttpSession();
        session.setAttribute("contributorId",owner.toString());
        session.setAttribute("absoluteExpiresAt",Instant.now().plusSeconds(3600));
        return session;
    }
}
