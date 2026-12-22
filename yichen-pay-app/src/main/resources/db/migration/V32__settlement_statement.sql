-- 结算对账单（ADR 0096）：发给商户核对的那份数必须是快照，批次后来冲红、重生成都不该改动它。
-- 两张表只增不改：没有 update / delete 路径，发错了就再生成一份新的（旧的那份留作审计）。
CREATE TABLE settlement_statement (
    id                  VARCHAR(64) PRIMARY KEY,
    batch_id            VARCHAR(64)  NOT NULL REFERENCES settlement_batch (id),
    merchant_id         VARCHAR(64)  NOT NULL,
    currency            VARCHAR(3)   NOT NULL,
    period_start        DATE         NOT NULL,
    period_end          DATE         NOT NULL,
    paid_minor          BIGINT       NOT NULL,
    refunded_minor      BIGINT       NOT NULL,
    net_minor           BIGINT       NOT NULL,
    item_count          INTEGER      NOT NULL,
    -- 生成时刻的批次状态：文件必须体现「这份数是出账那份还是冲红那份」
    batch_status        VARCHAR(16)  NOT NULL,
    journal_entry_no    VARCHAR(64),
    reversal_entry_no   VARCHAR(64),
    generated_at        TIMESTAMPTZ  NOT NULL,
    generated_by        VARCHAR(128) NOT NULL,
    CONSTRAINT ck_settlement_statement_batch_status CHECK (batch_status IN ('CONFIRMED', 'SETTLED', 'REVERSED')),
    CONSTRAINT ck_settlement_statement_net CHECK (net_minor = paid_minor - refunded_minor)
);

CREATE INDEX idx_settlement_statement_batch ON settlement_statement (batch_id, generated_at DESC);
CREATE INDEX idx_settlement_statement_merchant ON settlement_statement (merchant_id, generated_at DESC);

CREATE TABLE settlement_statement_item (
    id           BIGSERIAL PRIMARY KEY,
    statement_id VARCHAR(64) NOT NULL REFERENCES settlement_statement (id),
    line_no      INTEGER     NOT NULL,
    entry_no     VARCHAR(64) NOT NULL,
    kind         VARCHAR(16) NOT NULL,
    amount_minor BIGINT      NOT NULL,
    currency     VARCHAR(3)  NOT NULL,
    occurred_at  TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_settlement_statement_item UNIQUE (statement_id, line_no),
    CONSTRAINT ck_settlement_statement_item_kind CHECK (kind IN ('PAYMENT', 'REFUND')),
    CONSTRAINT ck_settlement_statement_item_amount CHECK (amount_minor > 0)
);
