package in.byw.payment.investigation;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("sandbox")
public class InvestigationService {
    private final InvestigationRepository repository;

    InvestigationService(InvestigationRepository repository) {
        this.repository = repository;
    }

    public record Event(String source, String type, String state, String reference, Integer attempts,
                        String errorCode, Instant recordedAt, Instant occurredAt, Long amountInMinorUnits, String currency) {}
    public record Report(UUID orderId, String providerOrderId, String status, long amountInPaise, long revision,
                         boolean timingHold, long acceptedCaptures, long ledgerCaptures, long unexpectedCaptures,
                         List<Event> events, boolean truncated) {}

    Report investigate(UUID orderId) {
        try {
            return repository.find(orderId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        } catch (SQLException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
}
