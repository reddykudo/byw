-- Summary reads start at the contributor's accepted attempts, then fetch their signed ledger entries.
CREATE INDEX idx_financial_transactions_attempt ON financial_transactions (payment_attempt_id)
    WHERE transaction_type IN ('PAYMENT_CAPTURE','REFUND','CHARGEBACK','FINANCIAL_CORRECTION');
