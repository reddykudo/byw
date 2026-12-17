package in.byw.payment.api;

import java.util.UUID;
import in.byw.payment.creation.PaymentOrderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
class ApiContractTest {
    @Autowired
    JsonMapper mapper;

    private static final String PAYMENT_ORDER = """
            {"orderId":"550e8400-e29b-41d4-a716-446655440020",
             "contributorId":"550e8400-e29b-41d4-a716-446655440010",
             %s
             "pricing":{"appreciationAmountInPaise":10000,"commissionAmountInPaise":100,
             "contributorEntitlementInPaise":9900,"estimatedGatewayFeeInPaise":205,
             "estimatedGatewayTaxInPaise":37,"totalPayableInPaise":10242,"currency":"INR"},
             "expiresAt":"2026-12-17T06:30:00Z"}
            """;

    @Test
    void acceptsOrderServicePaymentAccountReference() {
        UUID account = UUID.randomUUID();
        String json = PAYMENT_ORDER.formatted("\"paymentAccountId\":\"" + account + "\",");
        assertEquals(account, mapper.readValue(json, PaymentOrderRequest.class).paymentAccountId());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "", "\"paymentAccountId\":null,", "\"paymentAccountId\":\"invalid\",",
        "\"paymentAccountId\":\"550e8400-e29b-11d4-a716-446655440000\",",
        "\"paymentAccountId\":\"550e8400-e29b-41d4-a716-446655440000\",\"accountNumber\":\"forbidden\","
    })
    void rejectsMissingOrInvalidReferenceAndBankDetails(String fields) {
        assertThrows(JacksonException.class,
                () -> mapper.readValue(PAYMENT_ORDER.formatted(fields), PaymentOrderRequest.class));
    }

    record Input(UUID orderId, long amountInPaise, String name, boolean consent) {}

    @Test
    void normalizesUppercaseUuidAndKeepsExactPaise() {
        Input input = mapper.readValue("""
                {"orderId":"550E8400-E29B-41D4-A716-446655440002","amountInPaise":9223372036854775807,
                 "name":"Tea","consent":false}
                """, Input.class);
        assertEquals("550e8400-e29b-41d4-a716-446655440002", input.orderId().toString());
        assertEquals(Long.MAX_VALUE, input.amountInPaise());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "550e8400-e29b-11d4-a716-446655440002", "550e8400-e29b-41d4-0716-446655440002",
        " 550e8400-e29b-41d4-a716-446655440002", "550e8400-e29b-41d4-a716-446655440002 ",
        "1-2-4000-a000-3", "AAAAAAAAAAAAAAAAAAAAAA=="
    })
    void rejectsNoncanonicalIdentifiers(String value) {
        assertThrows(JacksonException.class, () -> mapper.readValue(mapper.writeValueAsString(value), UUID.class));
    }

    @Test
    void rejectsEmptyStringsForOptionalNumbersAndBooleans() {
        assertThrows(JacksonException.class, () -> mapper.readValue("\"\"", Long.class));
        assertThrows(JacksonException.class, () -> mapper.readValue("\"\"", Boolean.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "{'amountInPaise':1,'consent':true,'extra':0}",
        "{'amountInPaise':1,'consent':true,'consent':false}",
        "{'amountInPaise':1,'consent':true} {}",
        "{'amountInPaise':'1','consent':true}",
        "{'amountInPaise':1.0,'consent':true}",
        "{'amountInPaise':9223372036854775808,'consent':true}",
        "{'amountInPaise':null,'consent':true}",
        "{'amountInPaise':1,'consent':1}",
        "{'amountInPaise':1,'consent':'false'}",
        "{'amountInPaise':1,'consent':false,'name':12}"
    })
    void rejectsAmbiguousOrCoercedInput(String input) {
        String json = input.replace("'", "\"");
        assertThrows(JacksonException.class, () -> mapper.readValue(json, Input.class));
    }
}
