-- 多商户 API Key：每个商户可签发独立密钥，支付单幂等范围收敛到商户维度
CREATE TABLE merchant_api_key
(
    id          VARCHAR(64)  PRIMARY KEY,
    merchant_id VARCHAR(64)  NOT NULL REFERENCES merchant (id),
    name        VARCHAR(128) NOT NULL,
    key_prefix  VARCHAR(16)  NOT NULL,
    key_hash    CHAR(64)     NOT NULL UNIQUE,
    status      VARCHAR(16)  NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    revoked_at  TIMESTAMPTZ,
    CONSTRAINT ck_merchant_api_key_status CHECK (status IN ('ACTIVE', 'REVOKED'))
);

CREATE INDEX idx_merchant_api_key_merchant ON merchant_api_key (merchant_id);

-- 幂等键只在同一商户内唯一，不同商户可使用相同的商户订单号与幂等键
ALTER TABLE payment_order DROP CONSTRAINT uk_payment_idem;
ALTER TABLE payment_order
    ADD CONSTRAINT uk_payment_idem UNIQUE (merchant_id, merchant_order_no, idempotency_key);
