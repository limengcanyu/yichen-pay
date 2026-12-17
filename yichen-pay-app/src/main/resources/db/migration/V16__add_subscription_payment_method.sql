-- 订阅支付方式（M31-1）。只存渠道 token 与脱敏展示信息，不存卡号、CVV、完整 PAN。

CREATE TABLE subscription_payment_method
(
    id              VARCHAR(64) PRIMARY KEY,
    subscription_id VARCHAR(64)  NOT NULL REFERENCES subscription (id),
    provider        VARCHAR(32)  NOT NULL,
    token           VARCHAR(255) NOT NULL,
    brand           VARCHAR(32),
    last4           CHAR(4),
    exp_month       INT,
    exp_year        INT,
    status          VARCHAR(16)  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    version         BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_payment_method_status CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT ck_payment_method_exp_month CHECK (exp_month IS NULL OR (exp_month BETWEEN 1 AND 12))
);

-- 一个订阅同一时刻最多一个有效支付方式，并发绑定由该索引兜底
CREATE UNIQUE INDEX uk_payment_method_active ON subscription_payment_method (subscription_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_payment_method_subscription ON subscription_payment_method (subscription_id, created_at DESC);
