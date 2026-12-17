package in.byw.order.events.adapter.web;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class PaymentEventCodecTest {
    @Autowired PaymentEventCodec codec;
    private static final String ENVELOPE = """
            {"eventVersion":1,"eventId":"550E8400-E29B-41D4-A716-446655440001","eventType":"%s",
             "occurredAt":"2026-12-15T01:30:00.000Z","orderId":"550e8400-e29b-41d4-a716-446655440002",
             "contributorId":"550e8400-e29b-41d4-a716-446655440003",
             "paymentOrderId":"550e8400-e29b-41d4-a716-446655440004","paymentRevision":5,
             "data":{"paymentId":"550e8400-e29b-41d4-a716-446655440005",%s}}
            """;
    private static final String SUCCESS = ENVELOPE.formatted("PAYMENT_SUCCESSFUL", """
            "paymentStatus":"CAPTURED","accepted":true,"appreciationAmountInPaise":10000,
            "commissionAmountInPaise":1000,"contributorEntitlementInPaise":9000,
            "estimatedGatewayFeeInPaise":205,"estimatedGatewayTaxInPaise":37,
            "totalPaidInPaise":10242,"currency":"INR","capturedAt":"2026-12-15T01:29:00Z"
            """);
    private static final String FAILURE = ENVELOPE.formatted("PAYMENT_FAILED", """
            "paymentStatus":"FAILED","accepted":false,"failureCode":"PAYMENT_DECLINED",
            "failedAt":"2026-12-15T01:29:00Z","definitiveFailure":true,
            "hasUnresolvedPayments":false,"hasAcceptedPayment":false
            """);

    private String hash(String json) {
        return HexFormat.of().formatHex(codec.fingerprint(codec.decode(json.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    void matchesIndependentCanonicalGoldenVectors() {
        assertEquals("12ce1a6572b9b89573ddb49b7225d32a5db354088e9b6a421e6c8a2bfdb5a24f", hash(SUCCESS));
        assertEquals("26e3d8e7c9d33e2eee8b23c04995053633fbc638a52dab3520a655f42eecae0c", hash(FAILURE));
        assertEquals(hash(SUCCESS), hash(SUCCESS.replace(".000Z", "Z").replace("550E8400", "550e8400")));
        assertNotEquals(hash(FAILURE), hash(FAILURE.replace("DECLINED", "FAILED")));
    }

    @Test
    void rejectsMissingFlagsChangesInTypeOverflowAndAmbiguousInput() {
        for (String invalid : new String[]{
                FAILURE.replace("\"accepted\":false,", ""),
                FAILURE.replace("\"hasUnresolvedPayments\":false,", ""),
                FAILURE.replace("\"PAYMENT_DECLINED\"", "0"),
                FAILURE.replace("PAYMENT_DECLINED", "UNDEFINED"),
                SUCCESS.replace("10242", "10243"),
                SUCCESS.replace("9000", "9223372036854775807"),
                SUCCESS.replace("\"paymentRevision\":5", "\"paymentRevision\":0"),
                SUCCESS.replace("\"eventVersion\":1", "\"eventVersion\":1,\"eventVersion\":1"),
                SUCCESS.replace("\"eventVersion\":1", "\"eventVersion\":2"),
                SUCCESS.replace("41D4", "11D4"),
                SUCCESS.replace("PAYMENT_SUCCESSFUL", "PAYMENT_FAILED"),
                SUCCESS.replace("\"accepted\":true", "\"accepted\":1"),
                SUCCESS.replace("INR", "USD"), SUCCESS + "{}", " ".repeat(4097)}) {
            assertThrows(IllegalArgumentException.class, () -> hash(invalid));
        }
    }
}
