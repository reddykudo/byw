package in.byw.contributor.history.application;

import in.byw.contributor.application.RequestDeadline;
import in.byw.contributor.application.ContributorEvents;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ContributorHistoryServiceTest {
    private final OrderHistory orders = mock(OrderHistory.class);
    private final PaymentHistory payments = mock(PaymentHistory.class);
    private final Instant now = Instant.parse("2026-12-31T18:30:00Z");
    private final ContributorHistoryService service = new ContributorHistoryService(
            orders, payments, Clock.fixed(now, ZoneOffset.UTC), mock(ContributorEvents.class));
    private final UUID contributorId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final RequestDeadline deadline = new RequestDeadline(Duration.ofSeconds(15));

    @Test
    void emptyPageSkipsPayment() {
        when(orders.list(contributorId, 20, null, "request", deadline)).thenReturn(
                new OrderHistory.TransactionPage(List.of(), new OrderHistory.Pagination(20, false, null)));
        assertTrue(service.transactions(contributorId, 20, null, "request", deadline).transactions().isEmpty());
        verifyNoInteractions(payments);
    }

    @Test
    void wrongOrderAndAnonymousContactLeakFailBeforePayment() {
        when(orders.detail(contributorId, orderId, "request", deadline))
                .thenReturn(order(UUID.randomUUID(), null), order(orderId, "private"));
        for (int i = 0; i < 2; i++) {
            assertThrows(InvalidHistory.class, () -> service.transaction(contributorId, orderId, "request", deadline));
        }
        verifyNoInteractions(payments);
    }

    @Test
    void rejectsOverflowEvenWhenWrappedSumMatchesGross() {
        when(orders.detail(contributorId, orderId, "request", deadline)).thenReturn(order(orderId, null));
        var money = new PaymentHistory.FinancialTransaction(orderId, 100, Long.MIN_VALUE, Long.MIN_VALUE + 100);
        when(payments.batch(contributorId, List.of(orderId), "request", deadline))
                .thenReturn(new PaymentHistory.BatchSummary("INR", List.of(money)));
        assertThrows(InvalidHistory.class, () -> service.transaction(contributorId, orderId, "request", deadline));
    }

    @Test
    void dashboardUsesIndiaMonthAcrossYearBoundary() {
        var totals = new PaymentHistory.DashboardSummary("INR", 1, 100, 10, 90);
        when(payments.dashboard(contributorId, null, null, "request", deadline)).thenReturn(totals);
        when(payments.dashboard(contributorId, now, Instant.parse("2027-01-31T18:30:00Z"), "request", deadline))
                .thenReturn(totals);
        assertEquals(90, service.dashboard(contributorId, "request", deadline).currentMonth().netEarningsInPaise());
    }

    @Test
    void signedAdjustmentsPreserveOrderAmountAndPageOrder() {
        UUID second = UUID.randomUUID();
        var page = new OrderHistory.TransactionPage(List.of(order(orderId,null),order(second,null)),
                new OrderHistory.Pagination(20,false,null));
        when(orders.list(contributorId,20,null,"request",deadline)).thenReturn(page);
        var adjusted = new PaymentHistory.FinancialTransaction(orderId,-50,0,-50);
        var unchanged = new PaymentHistory.FinancialTransaction(second,100,10,90);
        when(payments.batch(contributorId,List.of(orderId,second),"request",deadline))
                .thenReturn(new PaymentHistory.BatchSummary("INR",List.of(unchanged,adjusted)));
        var rows = service.transactions(contributorId,20,null,"request",deadline).transactions();
        assertEquals(orderId,rows.getFirst().orderId());
        assertEquals(100,rows.getFirst().appreciation().amountInPaise());
        assertEquals(-50,rows.getFirst().financials().netEarningsInPaise());
        assertEquals(second,rows.getLast().orderId());
        when(orders.detail(contributorId,orderId,"request",deadline)).thenReturn(order(orderId,null));
        when(payments.batch(contributorId,List.of(orderId),"request",deadline))
                .thenReturn(new PaymentHistory.BatchSummary("INR",List.of(adjusted)));
        assertEquals(rows.getFirst(),service.transaction(contributorId,orderId,"request",deadline));
    }

    @Test
    void rejectsMissingExtraDuplicateAndUnbalancedEarnings() {
        when(orders.detail(contributorId,orderId,"request",deadline)).thenReturn(order(orderId,null));
        var row = new PaymentHistory.FinancialTransaction(orderId,100,10,90);
        var other = new PaymentHistory.FinancialTransaction(UUID.randomUUID(),100,10,90);
        var unbalanced = new PaymentHistory.FinancialTransaction(orderId,100,10,99);
        for (var invalid : List.of(new PaymentHistory.BatchSummary("INR",List.of()),
                new PaymentHistory.BatchSummary("INR",List.of(row,row)),
                new PaymentHistory.BatchSummary("INR",List.of(other)),
                new PaymentHistory.BatchSummary("INR",List.of(row,other)),
                new PaymentHistory.BatchSummary("USD",List.of(row)),
                new PaymentHistory.BatchSummary("INR",List.of(unbalanced)))) {
            when(payments.batch(contributorId,List.of(orderId),"request",deadline)).thenReturn(invalid);
            assertThrows(InvalidHistory.class, () -> service.transaction(contributorId,orderId,"request",deadline));
        }
    }

    private OrderHistory.OrderTransaction order(UUID id, String name) {
        return new OrderHistory.OrderTransaction(id, new OrderHistory.Appreciation("Coffee", 100),
                new OrderHistory.Appreciator(name, null, null, true), "SUCCESSFUL", now, now);
    }
}
