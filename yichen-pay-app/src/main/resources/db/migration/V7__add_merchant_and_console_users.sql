-- 多商户与控制台账号：支付单归属商户，控制台用户按商户隔离
CREATE TABLE merchant
(
    id         VARCHAR(64)  PRIMARY KEY,
    code       VARCHAR(64)  NOT NULL UNIQUE,
    name       VARCHAR(128) NOT NULL,
    status     VARCHAR(16)  NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    updated_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_merchant_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

-- 存量支付单统一归属默认商户，保证 merchant_id 可回填为NOT NULL
INSERT INTO merchant (id, code, name, status, created_at, updated_at)
VALUES ('MRC-DEFAULT', 'default', '默认商户', 'ACTIVE', now(), now());

CREATE TABLE app_user
(
    id            VARCHAR(64)  PRIMARY KEY,
    merchant_id   VARCHAR(64) REFERENCES merchant (id),
    username      VARCHAR(64)  NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(32)  NOT NULL,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMPTZ  NOT NULL,
    updated_at    TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_app_user_role CHECK (role IN ('PLATFORM_ADMIN', 'MERCHANT_USER'))
);

CREATE INDEX idx_app_user_merchant ON app_user (merchant_id);

ALTER TABLE payment_order ADD COLUMN merchant_id VARCHAR(64);
UPDATE payment_order SET merchant_id = 'MRC-DEFAULT' WHERE merchant_id IS NULL;
ALTER TABLE payment_order ALTER COLUMN merchant_id SET NOT NULL;
ALTER TABLE payment_order
    ADD CONSTRAINT fk_payment_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id);
CREATE INDEX idx_payment_merchant_created ON payment_order (merchant_id, created_at DESC);
