package in.byw.payment.lifecycle;

import in.byw.payment.attempt.EvidenceFailure.MissingEventTime;
import in.byw.payment.attempt.PaymentEvidenceWriter;
import in.byw.payment.provider.PaymentProvider.ProviderOrder;
import java.util.List;
import java.sql.*;
import java.util.UUID;
import in.byw.payment.provider.PaymentProvider.PaymentEvidence;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import in.byw.payment.application.PaymentFailure;
import static in.byw.payment.application.PaymentFailure.Reason.*;

@Repository
@Profile("sandbox & razorpay-test")
class DiscoveryRepository implements RecoveryStore {
    private final PaymentStore store;
    private final PaymentEvidenceWriter handler;

    DiscoveryRepository(PaymentStore store, PaymentEvidenceWriter handler) {
        this.store = store;
        this.handler = handler;
    }

    @Override
    public void record(PaymentState observed, ProviderOrder order, List<PaymentEvidence> payments,
                       String requestId, boolean completeList) {
        store.transaction(connection -> {
            var locked = store.load(connection, observed.orderId(), true);
            if (locked.discoveryVersion() != observed.discoveryVersion() || locked.revision() != observed.revision()) {
                return null;
            }
            if (locked.providerOrderId() == null) associate(connection, locked, order.providerOrderId());
            String source = completeList ? "RECONCILIATION" : "CHECKOUT_VERIFICATION";
            for (var payment : payments) {
                try {
                    handler.apply(connection, locked.paymentOrderId(), payment, requestId, source);
                } catch (MissingEventTime missing) {
                    // Keep the hold and the pending callback in this transaction.
                    continue;
                }
                if (payment.providerPaymentId().equals(locked.verificationId())) {
                    clearCallback(connection, locked.paymentOrderId());
                }
            }
            if (completeList) {
                var result = store.load(connection, observed.orderId(), false);
                if (result.canConfirmFailure(payments)) confirmFailure(connection, result, payments.getFirst());
            }
            return null;
        });
    }

    @Override
    public void queue(UUID id, String paymentId) {
        store.transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    UPDATE payment_orders SET verification_payment_id=?, discovery_due_at=now(),
                        discovery_version=discovery_version+1
                    WHERE id=? AND status='CREATED'
                      AND (verification_payment_id IS NULL OR verification_payment_id=?)
                    """)) {
                query.setString(1, paymentId);
                query.setObject(2, id);
                query.setString(3, paymentId);
                if (query.executeUpdate() == 0) throw new PaymentFailure(CONFLICT);
            }
            return null;
        });
    }

    @Override
    public PaymentState claim() {
        return store.transaction(connection -> {
            try (var query = connection.prepareStatement("""
                    UPDATE payment_orders SET discovery_version=discovery_version+1,
                        discovery_due_at=now()+interval '60 seconds',
                        reconciliation_attempt_count=reconciliation_attempt_count+1,last_reconciliation_at=now()
                    WHERE id=(SELECT id FROM payment_orders WHERE discovery_due_at<=now()
                        AND (status IN ('CREATED','UNKNOWN') OR
                            (status='CREATING' AND last_creation_attempt_at<now()-interval '60 seconds'))
                        ORDER BY discovery_due_at LIMIT 1 FOR UPDATE SKIP LOCKED)
                    RETURNING order_id
                    """); var row = query.executeQuery()) {
                return row.next() ? store.load(connection, row.getObject(1, UUID.class), false) : null;
            }
        });
    }

    private void associate(Connection connection, PaymentState state, String providerId) throws SQLException {
        UUID id = state.paymentOrderId();
        try (var update = connection.prepareStatement("""
                UPDATE payment_orders SET status='CREATED',provider_order_id=?,next_reconciliation_at=NULL,
                    payment_revision=payment_revision+1, version=version+1,updated_at=now() WHERE id=?
                """)) {
            update.setString(1, providerId);
            update.setObject(2, id);
            update.executeUpdate();
        }
        store.update(connection, """
                UPDATE idempotency_keys SET status='COMPLETED',version=version+1,updated_at=now()
                WHERE payment_order_id=? AND operation='CREATE_PAYMENT_ORDER' AND status='PROCESSING'
                """, id);
        try (var event = connection.prepareStatement("""
                INSERT INTO payment_events(id,payment_order_id,event_key,event_type,event_source,previous_status,new_status,request_id)
                VALUES(gen_random_uuid(),?,?,'PROVIDER_ORDER_RECONCILED','RECONCILIATION',?,'CREATED',?)
                """)) {
            event.setObject(1, id);
            event.setString(2, "PROVIDER_ORDER_RECONCILED:" + id);
            event.setString(3, state.status());
            event.setString(4, UUID.randomUUID().toString());
            event.executeUpdate();
        }
    }

    private void clearCallback(Connection connection, UUID id) throws SQLException {
        store.update(connection, "UPDATE payment_orders SET verification_payment_id=NULL WHERE id=?", id);
    }

    private void confirmFailure(Connection connection, PaymentState state, PaymentEvidence failed) throws SQLException {
        // Preserve the original event. A new revision communicates complete discovery to Order.
        try (var query = connection.prepareStatement("""
                WITH confirmed AS (
                    UPDATE payment_orders SET failed_revision=payment_revision+1,payment_revision=payment_revision+1,
                        version=version+1,updated_at=now() WHERE id=? RETURNING order_id,payment_revision,id
                ), evidence AS (
                    SELECT gen_random_uuid() event_id,c.order_id,c.payment_revision,e.payload
                    FROM confirmed c JOIN payment_attempts a ON a.payment_order_id=c.id
                    JOIN outbox_events e ON e.order_id=c.order_id AND e.event_type='PAYMENT_FAILED'
                        AND e.payload->'data'->>'paymentId'=a.id::text
                    WHERE a.provider_payment_id=? AND a.status='FAILED'
                    ORDER BY e.created_at DESC LIMIT 1
                )
                INSERT INTO outbox_events(id,order_id,event_type,event_key,payload)
                SELECT event_id,order_id,'PAYMENT_FAILED','PAYMENT_FAILED:'||order_id||':'||payment_revision,
                    payload || jsonb_build_object('eventId',event_id,'paymentRevision',payment_revision,
                        'occurredAt',to_char(clock_timestamp() AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
                        'data',(payload->'data') || jsonb_build_object('definitiveFailure',true,'hasUnresolvedPayments',false))
                FROM evidence
                """)) {
            query.setObject(1, state.paymentOrderId());
            query.setString(2, failed.providerPaymentId());
            if (query.executeUpdate() != 1) throw new PaymentFailure(CONFLICT);
        }
    }
}
