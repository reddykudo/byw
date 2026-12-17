package in.byw.order.history.application;

import in.byw.order.application.Deadline;
import in.byw.order.history.domain.SuccessfulOrder;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoryServiceTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID high = UUID.fromString("ffffffff-0000-4000-a000-000000000001");
    private final UUID low = UUID.fromString("00000000-0000-4000-a000-000000000002");
    private final Deadline deadline = () -> Duration.ofSeconds(5);
    private final HistoryReader reader = mock(HistoryReader.class);
    private final HistoryService.Decryptor decryptor = mock(HistoryService.Decryptor.class);
    private final HistoryService service = new HistoryService(reader, decryptor, step -> {});

    private SuccessfulOrder row(UUID contributorId, UUID orderId, boolean sharing) {
        return new SuccessfulOrder(orderId, contributorId, "Tea", 10000, "SUCCESSFUL", "INR", UUID.randomUUID(),
                Instant.EPOCH, Instant.EPOCH.plusSeconds(10), sharing, new byte[]{1}, null, null);
    }

    @Test
    void checksUnsignedOrderingAndNeverDecryptsHiddenOrLookaheadFields() {
        var first = row(owner, high, false);
        when(reader.list(owner, null, 2)).thenReturn(List.of(first, row(owner, low, true)));
        var page = service.list(owner, 1, null, deadline);
        assertEquals(first.position(), page.next());
        assertEquals(new HistoryService.Appreciator(null, null, null, true), page.transactions().getFirst().appreciator());
        verifyNoInteractions(decryptor);
    }

    @Test
    void checksAllRowsBeforeDecryptingAny() {
        var first = row(owner, high, true);
        when(reader.list(owner, null, 2)).thenReturn(List.of(first, row(UUID.randomUUID(), low, true)))
                .thenReturn(List.of(first, first)).thenReturn(List.of(row(owner, low, true), first));
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThrows(IllegalStateException.class, () -> service.list(owner, 1, null, deadline));
        }
        verifyNoInteractions(decryptor);
    }

    @Test
    void detailRequiresExactOrderAndDecryptsOnlyPresentSharedFields() {
        var shared = row(owner, high, true);
        when(reader.detail(owner, low)).thenReturn(Optional.of(shared));
        assertThrows(IllegalStateException.class, () -> service.detail(owner, low, deadline));
        verifyNoInteractions(decryptor);
        when(reader.detail(owner, high)).thenReturn(Optional.of(shared));
        when(decryptor.decrypt(high, "name", shared.name())).thenReturn("Fixture");
        var result = service.detail(owner, high, deadline);
        assertEquals(new HistoryService.Appreciator("Fixture", null, null, false), result.appreciator());
        verify(decryptor).decrypt(high, "name", shared.name());
        verifyNoMoreInteractions(decryptor);
    }
}
