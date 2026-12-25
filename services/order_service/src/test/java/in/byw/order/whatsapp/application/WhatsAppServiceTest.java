package in.byw.order.whatsapp.application;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static in.byw.order.whatsapp.application.NotificationStore.*;
import static in.byw.order.whatsapp.application.WhatsAppSender.*;
import static org.mockito.Mockito.*;

class WhatsAppServiceTest {
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final NotificationStore store = mock(NotificationStore.class);
    private final WhatsAppSender sender = mock(WhatsAppSender.class);
    private final WhatsAppService service = new WhatsAppService(store, sender,
            (id, bytes) -> "+919876543210", Clock.fixed(now, ZoneOffset.UTC), Duration.ofMinutes(1),
            List.of(Duration.ofMinutes(1), Duration.ofMinutes(5)), step -> {});

    private Job attempt(int count) {
        Job job = new Job(UUID.randomUUID(), UUID.randomUUID(), count, count, now.plusSeconds(60));
        when(store.claim(now, job.lockedUntil())).thenReturn(Optional.of(job));
        when(store.recipient(job, now)).thenReturn(Optional.of(new Recipient(new byte[32], 10242)));
        return job;
    }

    @Test
    void onlySafeFailuresRescheduleAndStopAtThree() {
        when(sender.send(anyString(), anyLong(), any(UUID.class))).thenReturn(new Result(Outcome.SAFE_RETRY, null));
        Job first = attempt(1);
        service.runOnce();
        verify(store).finish(first, now, Status.PENDING, now.plusSeconds(60), null, "SAFE_RETRY");
        Job second = attempt(2);
        service.runOnce();
        verify(store).finish(second, now, Status.PENDING, now.plusSeconds(300), null, "SAFE_RETRY");
        Job last = attempt(3);
        service.runOnce();
        verify(store).finish(last, now, Status.FAILED, null, null, "ATTEMPTS_EXHAUSTED");
    }

    @Test
    void ambiguousResponseAndProviderExceptionsNeverScheduleAnotherAttempt() {
        when(sender.send(anyString(), anyLong(), any(UUID.class))).thenReturn(new Result(Outcome.UNKNOWN, null))
                .thenThrow(new IllegalStateException("private provider response"));
        for (int i = 0; i < 2; i++) {
            Job job = attempt(1);
            service.runOnce();
            verify(store).finish(job, now, Status.UNKNOWN, null, null, "SEND_UNCERTAIN");
        }
    }

    @Test
    void permanentRejectionStopsImmediately() {
        Job job = attempt(1);
        when(sender.send(anyString(), anyLong(), any(UUID.class))).thenReturn(new Result(Outcome.REJECTED, null));
        service.runOnce();
        verify(store).finish(job, now, Status.FAILED, null, null, "PROVIDER_REJECTED");
    }
}
