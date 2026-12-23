-- 月度对账单（ADR 0100）：把月报冻结成发给商户的那一份。
-- 两张表只增不改：没有 update / delete 路径，数字变了就再生成一份新的，旧的那份留作审计。
CREATE TABLE settlement_month_statement (
    id                   VARCHAR(64) PRIMARY KEY,
    merchant_id          VARCHAR(64) NOT NULL,
    currency             VARCHAR(3)  NOT NULL,
    month                CHAR(7)     NOT NULL,
    month_start          DATE        NOT NULL,
    month_end_exclusive  DATE        NOT NULL,
    settled_count        INTEGER     NOT NULL,
    settled_minor        BIGINT      NOT NULL,
    reversed_count       INTEGER     NOT NULL,
    reversed_minor       BIGINT      NOT NULL,
    net_minor            BIGINT      NOT NULL,
    event_count          INTEGER     NOT NULL,
    generated_at         TIMESTAMPTZ NOT NULL,
    generated_by         VARCHAR(128) NOT NULL,
    CONSTRAINT ck_settlement_month_statement_net CHECK (net_minor = settled_minor - reversed_minor),
    CONSTRAINT ck_settlement_month_statement_range CHECK (month_end_exclusive > month_start),
    CONSTRAINT ck_settlement_month_statement_counts CHECK (settled_count >= 0 AND reversed_count >= 0
        AND event_count = settled_count + reversed_count)
);

CREATE INDEX idx_settlement_month_statement_period
    ON settlement_month_statement (merchant_id, month, currency, generated_at DESC);
CREATE INDEX idx_settlement_month_statement_merchant
    ON settlement_month_statement (merchant_id, generated_at DESC);

CREATE TABLE settlement_month_statement_item (
    id                 BIGSERIAL PRIMARY KEY,
    statement_id       VARCHAR(64) NOT NULL REFERENCES settlement_month_statement (id),
    line_no            INTEGER     NOT NULL,
    direction          VARCHAR(16) NOT NULL,
    batch_id           VARCHAR(64) NOT NULL,
    batch_status       VARCHAR(16) NOT NULL,
    currency           VARCHAR(3)  NOT NULL,
    period_start       DATE        NOT NULL,
    period_end         DATE        NOT NULL,
    net_minor          BIGINT      NOT NULL,
    journal_entry_no   VARCHAR(64),
    reversal_entry_no  VARCHAR(64),
    occurred_at        TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_settlement_month_statement_item UNIQUE (statement_id, line_no),
    CONSTRAINT ck_settlement_month_statement_item_direction CHECK (direction IN ('SETTLE', 'REVERSE')),
    -- 金额恒为正、方向由 direction 表达，同批次对账单（ADR 0096）
    CONSTRAINT ck_settlement_month_statement_item_amount CHECK (net_minor > 0)
);
