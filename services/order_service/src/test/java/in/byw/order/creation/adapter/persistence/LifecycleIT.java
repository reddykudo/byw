package in.byw.order.creation.adapter.persistence;

import in.byw.order.application.Deadline;
import in.byw.order.creation.application.*;
import in.byw.order.creation.domain.CreateOrderRequest;
import in.byw.order.events.application.PaymentEventService;
import in.byw.order.events.domain.PaymentEvent;
import in.byw.order.lifecycle.adapter.persistence.LifecycleRepository;
import in.byw.order.lifecycle.application.*;
import in.byw.order.lifecycle.domain.Aggregate;
import in.byw.order.lifecycle.domain.Order;
import in.byw.order.privacy.FieldEncryption;
import in.byw.order.whatsapp.adapter.persistence.WhatsAppRepository;
import in.byw.order.whatsapp.application.NotificationStore;
import in.byw.order.whatsapp.application.WhatsAppSender;
import in.byw.order.whatsapp.application.WhatsAppService;
import java.sql.DriverManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Timeout(30)
class LifecycleIT {
    private final String url = System.getenv("ORDER_TEST_JDBC_URL");
    private final String password = System.getenv("ORDER_TEST_PASSWORD");
    private final DataSource database = mock(DataSource.class);
    private final Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final PaymentGateway payments = mock(PaymentGateway.class);
    private final OrderGateway contributors = mock(OrderGateway.class);
    private final LifecycleLog log = (operation, step) -> {};
    private final LifecycleRepository store = new LifecycleRepository(database, clock);
    private final PaymentEventService events = new PaymentEventService(store, payments, clock, log);
    private final OrderStatusService status = new OrderStatusService(store, payments, contributors, clock, log);
    private final RetryService retries = new RetryService(store, payments, status, clock, log);
    private final RecoveryService recovery = new RecoveryService(store, payments, retries, clock, log);
    private final String migrationPassword = System.getenv().getOrDefault("ORDER_TEST_MIGRATION_PASSWORD", password);
    private final UUID orderId = UUID.randomUUID();
    private final UUID contributorId = UUID.randomUUID();
    private final UUID accountId = UUID.randomUUID();
    private final UUID aggregateId = UUID.randomUUID();
    private final UUID paymentId = UUID.randomUUID();
    private final String requestId = UUID.randomUUID().toString();
    private final Deadline deadline = () -> Duration.ofSeconds(10);
    private final OrderGateway.Checkout checkout = new OrderGateway.Checkout("RAZORPAY", "rzp_test_fixture",
            "order_test", 10242, "INR");
    private UUID reservation;

    @BeforeEach
    void connect() throws Exception {
        assertEquals("disposable-ci", System.getenv("ORDER_TEST_CLUSTER"));
        when(database.getConnection()).thenAnswer(call -> DriverManager.getConnection(url, "order_runtime", password));
        eligible(accountId);
    }

    private void eligible(UUID id) {
        when(contributors.eligibilityById(contributorId, requestId, deadline))
                .thenReturn(new OrderGateway.Eligibility(contributorId, "creator01", "Fixture", id, true, null));
    }

    private void create(boolean consent, boolean expired) throws Exception {
        Clock created = Clock.offset(clock, Duration.ofMinutes(expired ? -40 : -1));
        var preparation = new OrderPreparation(created, new FieldEncryption(1, Map.of(1, new byte[32]))::encrypt);
        var creation = new OrderCreationRepository(database, preparation);
        UUID item;
        try (var connection = database.getConnection(); var query = connection.createStatement();
             var rows = query.executeQuery("SELECT id FROM appreciation_items WHERE name='Tea'")) {
            assertTrue(rows.next());
            item = rows.getObject(1, UUID.class);
        }
        var pricing = new CreateOrderRequest.Pricing(10000, 205, 37, 10242, "INR");
        var request = new CreateOrderRequest("creator01", item, pricing,
                new CreateOrderRequest.Appreciator(null, "+919876543210", null), new CreateOrderRequest.Consent(false, consent));
        reservation = creation.reserve(UUID.randomUUID()).id();
        creation.create(new OrderStore.Creation(reservation, orderId, contributorId, accountId, request,
                pricing, preparation.encryptDetails(orderId, request), requestId));
    }

    private void bind(boolean ready) {
        new OrderFinalizationRepository(database, clock).finish(reservation, orderId,
                new OrderGateway.Payment(aggregateId, orderId, "CREATED", ready ? checkout : null, 1), requestId);
    }

    private Aggregate remote(String state, long revision) {
        var order = store.read(orderId);
        var capture = new Aggregate.Capture(paymentId, "CAPTURED", true, 10242, "INR", now);
        var result = new Aggregate(orderId, aggregateId, contributorId, state, revision, "FAILED".equals(state),
                "CHECKOUT_READY".equals(state) ? checkout : null, "SUCCESSFUL".equals(state) ? capture : null,
                order.amounts(), order.expiresAt());
        when(payments.fetch(orderId, requestId, deadline)).thenReturn(result);
        return result;
    }

    private PaymentEvent success(long revision) {
        return new PaymentEvent(UUID.randomUUID(), 1, "PAYMENT_SUCCESSFUL", now, orderId, contributorId,
                aggregateId, revision, new PaymentEvent.Success(paymentId, "CAPTURED", true, 10000, 1000, 9000,
                205, 37, 10242, "INR", now));
    }

    private PaymentEvent failure(long revision, boolean unresolved) {
        return new PaymentEvent(UUID.randomUUID(), 1, "PAYMENT_FAILED", now, orderId, contributorId,
                aggregateId, revision, new PaymentEvent.Failure(UUID.randomUUID(), "FAILED", false,
                PaymentEvent.FailureCode.OTHER, now, true, unresolved, false));
    }

    private boolean process(PaymentEvent event) {
        return events.process(event, new byte[32], requestId, deadline).duplicate();
    }

    private int count(String table) throws Exception {
        String column = table.equals("audit_logs") ? "entity_id" : "order_id";
        try (var connection = DriverManager.getConnection(url, "order_migration", migrationPassword);
             var query = connection.prepareStatement("SELECT count(*) FROM " + table + " WHERE " + column + "=?")) {
            query.setObject(1, orderId);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                return rows.getInt(1);
            }
        }
    }

    @Test
    void concurrentDeliveryCommitsOnceAndReturnsHistoricalReceipt() throws Exception {
        create(true, false);
        bind(true);
        var event = success(2);
        var gate = new CyclicBarrier(2);
        Callable<Boolean> delivery = () -> { gate.await(5, TimeUnit.SECONDS); return process(event); };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(delivery);
            var second = pool.submit(delivery);
            assertNotEquals(first.get(), second.get());
        }
        assertEquals(1, count("processed_events"));
        assertEquals(1, count("whatsapp_notification_jobs"));
        assertEquals(3, count("audit_logs"));
        byte[] different = new byte[32];
        different[0] = 1;
        assertThrows(OrderProblem.class, () -> events.process(event, different, requestId, deadline));
        assertFalse(process(failure(1, false)));
        assertFalse(process(success(3)));
        assertEquals(1, count("whatsapp_notification_jobs"));
        assertEquals(3, count("audit_logs"));
        var view = status.fetch(orderId, requestId, deadline);
        assertEquals(10242, view.receipt().totalPaidInPaise());
        assertNull(view.checkout());
        verifyNoInteractions(payments);
    }

    @Test
    void earlyCaptureRequiresEvidenceAndFinalizationCannotRegress() throws Exception {
        create(false, false);
        remote("FAILED", 2);
        var event = success(2);
        assertThrows(OrderProblem.class, () -> process(event));
        assertEquals(0, count("processed_events"));
        remote("SUCCESSFUL", 2);
        assertFalse(process(event));
        bind(true);
        assertEquals("SUCCESSFUL", store.read(orderId).status());
        assertEquals(0, count("whatsapp_notification_jobs"));
    }

    @Test
    void jobConstraintFailureRollsBackEventOrderAndAudit() throws Exception {
        create(true, false);
        bind(true);
        try (var connection = database.getConnection(); var query = connection.prepareStatement(
                "INSERT INTO whatsapp_notification_jobs(id, order_id) VALUES(gen_random_uuid(),?)")) {
            query.setObject(1, orderId);
            query.executeUpdate();
        }
        assertThrows(OrderProblem.class, () -> process(success(2)));
        assertEquals(0, count("processed_events"));
        assertEquals(2, count("audit_logs"));
        assertEquals("PAYMENT_PENDING", store.read(orderId).status());
    }

    @Test
    void onlyDefinitiveFailureReopensAndOldFailureCannotUndoRetry() throws Exception {
        create(false, false);
        bind(true);
        process(failure(2, true));
        assertTrue(store.read(orderId).pending());
        process(failure(3, false));
        assertTrue(store.read(orderId).created());
        remote("FAILED", 3);
        assertTrue(status.fetch(orderId, requestId, deadline).retryAllowed());
        var before = store.read(orderId);
        when(payments.authorize(eq(before), any(), eq(requestId), same(deadline))).thenReturn(
                new PaymentGateway.Retry(aggregateId, orderId, "CHECKOUT_READY", 4, checkout, null));
        UUID key = UUID.randomUUID();
        assertEquals(checkout, retries.retry(orderId, key, requestId, deadline).checkout());
        assertThrows(OrderProblem.class, () -> retries.retry(orderId, key, requestId, deadline));
        process(failure(3, false));
        var after = store.read(orderId);
        assertTrue(after.pending());
        assertEquals(before.amounts(), after.amounts());
        assertEquals(before.expiresAt(), after.expiresAt());
        assertEquals(accountId, after.paymentAccountId());
    }

    @Test
    void changedAccountBlocksRetryAndCheckout() throws Exception {
        create(false, false);
        bind(false);
        eligible(UUID.randomUUID());
        remote("FAILED", 2);
        assertFalse(status.fetch(orderId, requestId, deadline).retryAllowed());
        var failure = assertThrows(OrderProblem.class, () -> retries.retry(orderId, UUID.randomUUID(), requestId, deadline));
        assertEquals("CONTRIBUTOR_NOT_AVAILABLE", failure.getMessage());
        verify(payments, never()).authorize(any(), any(), any(), any());
    }

    @Test
    void sameKeyAfterTimeoutReadsExactOperationWithoutResending() throws Exception {
        create(false, false);
        bind(false);
        remote("FAILED", 2);
        UUID key = UUID.randomUUID();
        when(payments.authorize(any(), any(), any(), any())).thenThrow(new CreationFailure(CreationFailure.Reason.TIMEOUT));
        assertThrows(CreationFailure.class, () -> retries.retry(orderId, key, requestId, deadline));
        var saved = store.reserve(key);
        assertEquals("PROCESSING", saved.status());
        assertThrows(OrderProblem.class, () -> retries.retry(UUID.randomUUID(), key, requestId, deadline));
        when(payments.operation(saved.id(), requestId, deadline))
                .thenReturn(new PaymentGateway.Operation(saved.id(), orderId, aggregateId, "COMPLETED"));
        remote("CHECKOUT_READY", 3);
        assertEquals(checkout, retries.retry(orderId, key, requestId, deadline).checkout());
        verify(payments, times(1)).authorize(any(), eq(saved.id()), any(), any());
    }

    @Test
    void staleCreationRecoversFromAggregateAndFencesOldWorker() throws Exception {
        create(false, false);
        var stale = store.stale(now.plusSeconds(120), new UUID(0, 0)).stream()
                .filter(row -> reservation.equals(row.id())).findFirst().orElseThrow();
        remote("PROCESSING", 1);
        recovery.recover(stale, requestId, deadline);
        assertNull(store.read(orderId).paymentOrderId());
        remote("CHECKOUT_READY", 2);
        recovery.recover(stale, requestId, deadline);
        assertTrue(store.read(orderId).pending());
        assertThrows(OrderProblem.class, () -> recovery.recover(stale, requestId, deadline));
        assertEquals(checkout, status.fetch(orderId, requestId, deadline).checkout());
        eligible(UUID.randomUUID());
        assertNull(status.fetch(orderId, requestId, deadline).checkout());
    }

    @Test
    void unresolvedExpiryWaitsThenAcceptsLateCapture() throws Exception {
        create(false, true);
        bind(false);
        assertTrue(store.due(now, new UUID(0, 0)).contains(orderId));
        remote("PAYMENT_IN_PROGRESS", 2);
        recovery.expire(orderId, requestId, deadline);
        assertTrue(store.read(orderId).created());
        remote("FAILED", 3);
        recovery.expire(orderId, requestId, deadline);
        assertEquals("EXPIRED", store.read(orderId).status());
        assertFalse(process(success(4)));
        assertTrue(store.read(orderId).paid());
    }

    @Test
    void timeoutAndStaleReadsNeverExposeCheckoutOrMutateOrders() throws Exception {
        create(false, false);
        bind(true);
        process(failure(3, true));
        var before = store.read(orderId);
        remote("CHECKOUT_READY", 1);
        assertEquals("UNKNOWN", status.fetch(orderId, requestId, deadline).paymentStatus());
        when(payments.fetch(orderId, requestId, deadline)).thenThrow(new CreationFailure(CreationFailure.Reason.TIMEOUT));
        var view = status.fetch(orderId, requestId, deadline);
        assertEquals("UNKNOWN", view.paymentStatus());
        assertFalse(view.retryAllowed());
        assertNull(view.checkout());
        assertEquals(before, store.read(orderId));
    }

    @Test
    void competingRetryKeysAuthorizeOnlyOneMutation() throws Exception {
        create(false, false);
        bind(false);
        var remote = remote("FAILED", 2);
        var gate = new CyclicBarrier(2);
        when(payments.fetch(orderId, requestId, deadline)).thenAnswer(call -> {
            gate.await(5, TimeUnit.SECONDS);
            return remote;
        });
        when(payments.authorize(any(), any(), any(), any())).thenReturn(
                new PaymentGateway.Retry(aggregateId, orderId, "PROCESSING", 3, null, null));
        Callable<String> submit = () -> {
            try {
                return retries.retry(orderId, UUID.randomUUID(), requestId, deadline).paymentStatus();
            } catch (OrderProblem blocked) {
                return blocked.getMessage();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(submit);
            var second = pool.submit(submit);
            assertEquals(Set.of("PROCESSING", "PAYMENT_RETRY_IN_PROGRESS"), Set.of(first.get(), second.get()));
        }
        verify(payments).authorize(any(), any(), any(), any());
        doReturn(remote).when(payments).fetch(orderId, requestId, deadline);
        assertFalse(status.fetch(orderId, requestId, deadline).retryAllowed());
    }

    @Test
    void captureDuringAuthorizationWinsAndHidesCheckout() throws Exception {
        create(false, false);
        bind(false);
        remote("FAILED", 2);
        when(payments.authorize(any(), any(), any(), any())).thenAnswer(call -> {
            process(success(4));
            return new PaymentGateway.Retry(aggregateId, orderId, "CHECKOUT_READY", 3, checkout, null);
        });
        var result = retries.retry(orderId, UUID.randomUUID(), requestId, deadline);
        assertEquals("SUCCESSFUL", result.status());
        assertNull(result.checkout());
        assertEquals(4, store.read(orderId).revision());
    }

    @Test
    void staleCaptureNeedsMatchingEvidenceBeforeAdvancing() throws Exception {
        create(false, false);
        bind(true);
        process(failure(5, true));
        var event = success(4);
        remote("SUCCESSFUL", 4);
        assertThrows(OrderProblem.class, () -> process(event));
        assertTrue(store.read(orderId).pending());
        remote("SUCCESSFUL", 6);
        assertFalse(process(event));
        assertEquals(6, store.read(orderId).revision());
        assertTrue(store.read(orderId).paid());
    }

    @Test
    void remoteSuccessHasNoReceiptUntilEventAndIncorrectAmountsRollback() throws Exception {
        create(false, false);
        bind(true);
        remote("SUCCESSFUL", 2);
        var snapshot = status.fetch(orderId, requestId, deadline);
        assertEquals("SUCCESSFUL", snapshot.paymentStatus());
        assertEquals("PAYMENT_PENDING", snapshot.status());
        assertNull(snapshot.receipt());
        var wrong = new PaymentEvent(UUID.randomUUID(), 1, "PAYMENT_SUCCESSFUL", now, orderId, contributorId,
                aggregateId, 2, new PaymentEvent.Success(paymentId, "CAPTURED", true, 10000, 999, 9001,
                205, 37, 10242, "INR", now));
        assertEquals("PAYMENT_SNAPSHOT_MISMATCH", assertThrows(OrderProblem.class, () -> process(wrong)).getMessage());
        assertEquals(0, count("processed_events"));
        assertFalse(process(success(2)));
    }

    @Test
    void missingExactRetryOperationNeverReopensOrSendsAgain() throws Exception {
        create(false, false);
        bind(false);
        remote("FAILED", 2);
        UUID key = UUID.randomUUID();
        when(payments.authorize(any(), any(), any(), any())).thenReturn(
                new PaymentGateway.Retry(aggregateId, orderId, "PROCESSING", 3, null, null));
        assertEquals("PROCESSING", retries.retry(orderId, key, requestId, deadline).paymentStatus());
        var saved = store.reserve(key);
        when(payments.operation(saved.id(), requestId, deadline))
                .thenThrow(new CreationFailure(CreationFailure.Reason.UNAVAILABLE));
        assertThrows(CreationFailure.class, () -> recovery.recover(saved, requestId, deadline));
        assertEquals(saved, store.reserve(key));
        assertThrows(OrderProblem.class, () -> retries.retry(orderId, UUID.randomUUID(), requestId, deadline));
        verify(payments, times(1)).authorize(any(), any(), any(), any());
    }

    @Test
    void acceptedPaymentIdAndAggregateCannotChange() throws Exception {
        create(false, false);
        bind(true);
        process(success(2));
        var mismatch = new PaymentEvent(UUID.randomUUID(), 1, "PAYMENT_SUCCESSFUL", now, orderId, contributorId,
                UUID.randomUUID(), 3, success(3).data());
        assertEquals("PAYMENT_ASSOCIATION_MISMATCH", assertThrows(OrderProblem.class, () -> process(mismatch)).getMessage());
        var other = new PaymentEvent(UUID.randomUUID(), 1, "PAYMENT_SUCCESSFUL", now, orderId, contributorId,
                aggregateId, 4, new PaymentEvent.Success(UUID.randomUUID(), "CAPTURED", true, 10000, 1000, 9000,
                205, 37, 10242, "INR", now));
        assertEquals("PAYMENT_EVENT_CONFLICT", assertThrows(OrderProblem.class, () -> process(other)).getMessage());
        assertEquals(1, count("processed_events"));
        assertEquals(paymentId, store.read(orderId).acceptedId());
    }

    @Test
    void rejectedUpstreamSnapshotNeverExposesCheckout() throws Exception {
        create(false, false);
        bind(true);
        var snapshot = store.read(orderId);
        var bad = new Aggregate(orderId, UUID.randomUUID(), contributorId, "CHECKOUT_READY", 2, false,
                checkout, null, snapshot.amounts(), snapshot.expiresAt());
        when(payments.fetch(orderId, requestId, deadline)).thenReturn(bad);
        assertEquals(502, assertThrows(OrderProblem.class, () -> status.fetch(orderId, requestId, deadline)).status);
        assertEquals(snapshot, store.read(orderId));
    }

    // Use a separate due time so other test orders in the same database never get claimed.
    private final Instant due = Instant.parse("2001-01-01T00:00:00Z");
    private final WhatsAppRepository jobs = new WhatsAppRepository(database);

    private void scheduleNotification() throws Exception {
        create(true, false);
        bind(true);
        process(success(2));
        editFixture("UPDATE whatsapp_notification_jobs SET next_attempt_at='2001-01-01T00:00:00Z' WHERE order_id=?");
    }

    private void editFixture(String sql) throws Exception {
        try (var connection = DriverManager.getConnection(url, "order_migration", migrationPassword);
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, orderId);
            assertEquals(1, statement.executeUpdate());
        }
    }

    private String notificationState() {
        try (var connection = database.getConnection();
             var statement = connection.prepareStatement("""
                     SELECT status, attempt_count, last_error_code, provider_message_id
                     FROM whatsapp_notification_jobs WHERE order_id=?
                     """)) {
            statement.setObject(1, orderId);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getString(1) + ":" + rows.getInt(2) + ":" + rows.getString(3) + ":" + rows.getString(4);
            }
        } catch (Exception failure) {
            throw new AssertionError(failure);
        }
    }

    private WhatsAppService worker(Instant time, WhatsAppSender sender) {
        var encryption = new FieldEncryption(1, Map.of(1, new byte[32]));
        return new WhatsAppService(jobs, sender, (id, bytes) -> encryption.decrypt(id, "phone", bytes),
                Clock.fixed(time, ZoneOffset.UTC), Duration.ofSeconds(60),
                List.of(Duration.ofMinutes(1), Duration.ofMinutes(5)), step -> {});
    }

    @Test
    void twoWorkersSendOnceAfterCommitEvenWithoutSharingConsent() throws Exception {
        scheduleNotification();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var service = worker(due, (phone, amount, jobId) -> {
            assertEquals("PROCESSING:1:null:null", notificationState());
            assertEquals("+919876543210", phone);
            assertEquals(10242, amount);
            calls.incrementAndGet();
            return new WhatsAppSender.Result(WhatsAppSender.Outcome.ACCEPTED, "wamid.fixture");
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(service::runOnce);
            var second = pool.submit(service::runOnce);
            first.get();
            second.get();
        }
        service.runOnce();
        assertEquals(1, calls.get());
        assertEquals("SENT:1:null:wamid.fixture", notificationState());
    }

    @Test
    void retryRechecksConsentBeforeDecryption() throws Exception {
        scheduleNotification();
        worker(due, (phone, amount, jobId) -> new WhatsAppSender.Result(WhatsAppSender.Outcome.SAFE_RETRY, null)).runOnce();
        assertTrue(jobs.claim(due.plusSeconds(59), due.plusSeconds(119)).isEmpty());
        editFixture("UPDATE order_appreciator_details SET whatsapp_consent=false, phone_encrypted='x' WHERE order_id=?");
        worker(due.plusSeconds(60), (phone, amount, jobId) -> fail("no consent")).runOnce();
        assertEquals("FAILED:2:NOT_ELIGIBLE:null", notificationState());
        assertEquals("SUCCESSFUL", store.read(orderId).status());
    }

    @Test
    void expiredLeasesAndStaleVersionsCannotFinalizeOrResend() throws Exception {
        scheduleNotification();
        var job = jobs.claim(due, due.plusSeconds(60)).orElseThrow();
        var stale = new NotificationStore.Job(job.id(), orderId, 1, job.version()-1, job.lockedUntil());
        assertFalse(jobs.finish(stale, due, NotificationStore.Status.SENT, null, "wamid.late", null));
        assertFalse(jobs.finish(job, due.plusSeconds(60), NotificationStore.Status.SENT, null, "wamid.late", null));
        worker(due.plusSeconds(60), (phone, amount, jobId) -> fail("lease expired")).runOnce();
        assertEquals("UNKNOWN:1:LEASE_EXPIRED:null", notificationState());
        assertTrue(jobs.claim(due.plusSeconds(600), due.plusSeconds(660)).isEmpty());
        assertEquals("SUCCESSFUL", store.read(orderId).status());
    }

    @Test
    void corruptPhoneDoesNotSendOrChangeSuccessfulOrder() throws Exception {
        scheduleNotification();
        editFixture("UPDATE order_appreciator_details SET phone_encrypted='x' WHERE order_id=?");
        worker(due, (phone, amount, jobId) -> fail("invalid phone")).runOnce();
        assertEquals("FAILED:1:PHONE_UNAVAILABLE:null", notificationState());
        assertEquals("SUCCESSFUL", store.read(orderId).status());
    }
}
