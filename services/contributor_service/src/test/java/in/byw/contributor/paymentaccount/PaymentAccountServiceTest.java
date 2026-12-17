package in.byw.contributor.paymentaccount;

import in.byw.contributor.application.ContributorEvents;
import in.byw.contributor.application.ContributorFailure;
import in.byw.contributor.application.ContributorTransactions;
import in.byw.contributor.paymentaccount.application.PaymentAccountService;
import in.byw.contributor.paymentaccount.application.PaymentAccounts;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PaymentAccountServiceTest {
    private final PaymentAccounts accounts = mock(PaymentAccounts.class);
    private final ContributorTransactions transactions = mock(ContributorTransactions.class);
    private final PaymentAccountService.Encryptor encryption = mock(PaymentAccountService.Encryptor.class);
    private final PaymentAccountService service = new PaymentAccountService(accounts, transactions, encryption,
            Clock.systemUTC(), mock(ContributorEvents.class), 10, 12);

    @Test
    void rejectsNumbersOutsideConfiguredBoundsBeforeEncryption() {
        for (String number : new String[]{"012345678", "0123456789012", "00012345 6", "٠١٢٣٤٥٦٧٨٩"}) {
            var details = new PaymentAccountService.Details("Private", number, number, "SBIN0001234");
            assertThrows(ContributorFailure.InvalidInput.class, () -> service.submit(UUID.randomUUID(), details));
        }
        verifyNoInteractions(encryption, accounts, transactions);
    }

    @Test
    void protectsRequestAndPersistenceObjectsFromIncidentalLogging() {
        var details = new PaymentAccountService.Details("Private", "000123456789", "000123456789", "SBIN0001234");
        var review = new PaymentAccountService.Review("VERIFIED", "ACTIVE", "Private");
        assertEquals("Details[redacted]", details.toString());
        assertEquals("Review[redacted]", review.toString());
        var account = new PaymentAccounts.Submission(UUID.randomUUID(), UUID.randomUUID(), new byte[10],
                new byte[10], "6789", "SBIN0001234", Clock.systemUTC().instant());
        assertEquals("Submission[redacted]", account.toString());
    }
}
