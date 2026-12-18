-- 套餐价目版本化（ADR 0046）。
-- 一个套餐可以有多个价目版本，retired_at IS NULL 的那行是唯一在售价；
-- plan 表的 amount_minor / currency 退化为「在售价投影」，改价时同事务同步。
CREATE TABLE plan_price (
    id             VARCHAR(64)  PRIMARY KEY,
    plan_id        VARCHAR(64)  NOT NULL,
    version_no     INT          NOT NULL,
    amount_minor   BIGINT       NOT NULL,
    currency       VARCHAR(3)   NOT NULL,
    effective_from TIMESTAMPTZ  NOT NULL,
    status         VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
    retired_at     TIMESTAMPTZ,
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_plan_price_plan FOREIGN KEY (plan_id) REFERENCES plan (id),
    CONSTRAINT ck_plan_price_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_plan_price_version CHECK (version_no > 0),
    CONSTRAINT ck_plan_price_status CHECK (status IN ('ACTIVE', 'RETIRED')),
    CONSTRAINT ck_plan_price_retired CHECK ((status = 'ACTIVE' AND retired_at IS NULL)
        OR (status = 'RETIRED' AND retired_at IS NOT NULL))
);

-- 版本号在套餐内唯一，并发改价靠这个索引兜底
CREATE UNIQUE INDEX uk_plan_price_version ON plan_price (plan_id, version_no);
-- 同一套餐同时只有一个在售价
CREATE UNIQUE INDEX uk_plan_price_active ON plan_price (plan_id) WHERE retired_at IS NULL;

-- 存量套餐各自回填一条 v1 在售价，生效时间取套餐创建时间
INSERT INTO plan_price (id, plan_id, version_no, amount_minor, currency, effective_from, status, created_at)
SELECT 'PRC-' || replace(gen_random_uuid()::text, '-', ''),
       p.id,
       1,
       p.amount_minor,
       p.currency,
       p.created_at,
       'ACTIVE',
       p.created_at
FROM plan p;

-- 订阅溯源到具体价目版本；存量订阅为空，表示 V20 之前创建、无价目来源
ALTER TABLE subscription ADD COLUMN plan_price_id VARCHAR(64);
ALTER TABLE subscription
    ADD CONSTRAINT fk_subscription_plan_price FOREIGN KEY (plan_price_id) REFERENCES plan_price (id);
