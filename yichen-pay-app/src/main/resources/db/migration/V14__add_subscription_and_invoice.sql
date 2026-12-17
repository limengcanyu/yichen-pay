-- 订阅与账单落库（M30-1）。账期边界由调用方给定，表上只做基本一致性约束。

CREATE TABLE subscription
(
    id                   VARCHAR(64) PRIMARY KEY,
    customer_id          VARCHAR(64) NOT NULL,
    plan_code            VARCHAR(64) NOT NULL,
    amount_minor         BIGINT      NOT NULL,
    currency             VARCHAR(3)  NOT NULL,
    status               VARCHAR(16) NOT NULL,
    current_period_start TIMESTAMPTZ NOT NULL,
    current_period_end   TIMESTAMPTZ NOT NULL,
    trial_end            TIMESTAMPTZ NOT NULL,
    cancel_at_period_end BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at           TIMESTAMPTZ NOT NULL,
    updated_at           TIMESTAMPTZ NOT NULL,
    version              BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_subscription_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_subscription_period CHECK (current_period_end > current_period_start),
    CONSTRAINT ck_subscription_status CHECK (status IN ('TRIALING', 'ACTIVE', 'PAST_DUE', 'CANCELED'))
);

CREATE INDEX idx_subscription_customer ON subscription (customer_id, created_at DESC);
-- 供 M30-2 的到期扫描使用
CREATE INDEX idx_subscription_status_period ON subscription (status, current_period_end);

CREATE TABLE invoice
(
    id               VARCHAR(64) PRIMARY KEY,
    subscription_id  VARCHAR(64) NOT NULL REFERENCES subscription (id),
    amount_minor     BIGINT      NOT NULL,
    currency         VARCHAR(3)  NOT NULL,
    status           VARCHAR(16) NOT NULL,
    period_start     TIMESTAMPTZ NOT NULL,
    period_end       TIMESTAMPTZ NOT NULL,
    due_at           TIMESTAMPTZ NOT NULL,
    issued_at        TIMESTAMPTZ,
    paid_at          TIMESTAMPTZ,
    payment_order_id VARCHAR(64),
    void_reason      VARCHAR(512),
    created_at       TIMESTAMPTZ NOT NULL,
    updated_at       TIMESTAMPTZ NOT NULL,
    version          BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT uk_invoice_period UNIQUE (subscription_id, period_start),
    CONSTRAINT ck_invoice_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_invoice_period CHECK (period_end > period_start),
    CONSTRAINT ck_invoice_status CHECK (status IN ('DRAFT', 'OPEN', 'PAID', 'VOID'))
);

CREATE INDEX idx_invoice_subscription ON invoice (subscription_id, period_start DESC);
-- 供 M30-3 的逾期扫描使用
CREATE INDEX idx_invoice_status_due ON invoice (status, due_at);
