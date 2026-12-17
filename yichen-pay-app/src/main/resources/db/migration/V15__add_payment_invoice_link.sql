-- 账单收款（M30-3）：支付单关联账单，并保证同一账单最多一张在途单。
-- 关联不写入支付单聚合，只落在表与仓储层，与 merchant_id 的处理方式一致。

ALTER TABLE payment_order ADD COLUMN invoice_id VARCHAR(64) REFERENCES invoice (id);

-- 同一账单最多一张在途单；失败或关闭后可以重新发起收款
CREATE UNIQUE INDEX uk_payment_invoice_active ON payment_order (invoice_id)
    WHERE invoice_id IS NOT NULL AND status IN ('CREATED', 'PAYING');

CREATE INDEX idx_payment_invoice ON payment_order (invoice_id);
