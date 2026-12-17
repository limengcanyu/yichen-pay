-- 订阅的商户归属：账单、支付方式、扣款单沿 subscription_id 继承这个归属（ADR 0037）
ALTER TABLE subscription ADD COLUMN merchant_id VARCHAR(64) NOT NULL DEFAULT 'MRC-DEFAULT';

-- 存量订阅统一归属默认商户，与 M30 期间落在 payment_order 上的归属保持一致
ALTER TABLE subscription
    ADD CONSTRAINT fk_subscription_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id);

CREATE INDEX idx_subscription_merchant ON subscription (merchant_id, created_at DESC);
