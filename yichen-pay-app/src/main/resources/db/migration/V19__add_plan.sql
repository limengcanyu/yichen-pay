-- 套餐主数据（ADR 0043）：价格、账期长度与试用天数，按套餐创建订阅时由平台推导。
-- period_days 是等长账期天数（30 近似月付、365 近似年付），不是自然月语义。
-- trial_days >= 1：Subscription 聚合要求 trialEnd > createdAt，零试用需要先改不变量。
CREATE TABLE plan (
    id           VARCHAR(64)  PRIMARY KEY,
    merchant_id  VARCHAR(64)  NOT NULL,
    code         VARCHAR(64)  NOT NULL,
    name         VARCHAR(128) NOT NULL,
    amount_minor BIGINT       NOT NULL,
    currency     VARCHAR(3)   NOT NULL,
    period_days  INT          NOT NULL,
    trial_days   INT          NOT NULL DEFAULT 14,
    status       VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    created_at   TIMESTAMPTZ  NOT NULL,
    updated_at   TIMESTAMPTZ  NOT NULL,
    version      BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT fk_plan_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id),
    CONSTRAINT ck_plan_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_plan_period CHECK (period_days > 0),
    CONSTRAINT ck_plan_trial CHECK (trial_days >= 1),
    CONSTRAINT ck_plan_status CHECK (status IN ('ACTIVE', 'ARCHIVED'))
);

-- 同一商户内套餐编码唯一；不同商户可以有各自的 PRO
CREATE UNIQUE INDEX uk_plan_merchant_code ON plan (merchant_id, code);
CREATE INDEX idx_plan_merchant_created ON plan (merchant_id, created_at DESC);
