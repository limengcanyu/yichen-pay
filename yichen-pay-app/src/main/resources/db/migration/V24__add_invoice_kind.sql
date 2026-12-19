-- 升级换套餐的补差账单（ADR 0052）：账单区分「按期账单」与「补差账单」。
ALTER TABLE invoice
    ADD COLUMN invoice_kind VARCHAR(16) NOT NULL DEFAULT 'PERIOD';

ALTER TABLE invoice
    ADD CONSTRAINT ck_invoice_kind CHECK (invoice_kind IN ('PERIOD', 'PRORATION'));

COMMENT ON COLUMN invoice.invoice_kind IS '账单类型：PERIOD 按期账单，PRORATION 升级补差账单（ADR 0052）';
