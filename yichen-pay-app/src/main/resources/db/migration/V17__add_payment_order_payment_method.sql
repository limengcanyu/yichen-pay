-- 扣款单记住发起时使用的支付方式，供结果未知时用同一幂等键与同一 token 重放收口（ADR 0035）。
-- 普通支付单为空；历史扣款单也为空，收口任务会跳过并告警。
ALTER TABLE payment_order
    ADD COLUMN payment_method_id VARCHAR(64);

ALTER TABLE payment_order
    ADD CONSTRAINT fk_payment_order_payment_method
        FOREIGN KEY (payment_method_id) REFERENCES subscription_payment_method (id);

-- 结果未知收口按「在途 + 更新时间」扫描，只索引 PAYING 行
CREATE INDEX idx_payment_order_unknown_charge
    ON payment_order (updated_at)
    WHERE status = 'PAYING';
