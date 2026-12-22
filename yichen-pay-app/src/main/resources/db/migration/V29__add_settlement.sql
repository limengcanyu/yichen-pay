-- 结算批次（ADR 0092）：把「商户待结算净额」单据化。本步骤只单据化，不动钱——不写凭证、不改 2201 余额。
CREATE TABLE settlement_batch
(
    id             VARCHAR(64) PRIMARY KEY,
    merchant_id    VARCHAR(64) NOT NULL REFERENCES merchant (id),
    currency       VARCHAR(3)  NOT NULL,
    period_start   DATE        NOT NULL,
    period_end     DATE        NOT NULL,
    paid_minor     BIGINT      NOT NULL,
    refunded_minor BIGINT      NOT NULL,
    item_count     INT         NOT NULL,
    status         VARCHAR(16) NOT NULL,
    -- 作废原因：作废是状态不删明细，没有原因事后无法解释为什么这批数不算（同 invoice.void_reason）
    void_reason    VARCHAR(512),
    created_at     TIMESTAMPTZ NOT NULL,
    updated_at     TIMESTAMPTZ NOT NULL,
    version        BIGINT      NOT NULL DEFAULT 0,
    CONSTRAINT ck_settlement_period CHECK (period_end > period_start),
    CONSTRAINT ck_settlement_status CHECK (status IN ('DRAFT', 'CONFIRMED', 'VOID'))
);

-- 同一商户同一币种同一区间只能有一份「生效」批次：重复生成必然是误操作；
-- 作废的批次不占位，否则区间选错就再也修不回来（ADR 0092 决策 2）
CREATE UNIQUE INDEX uk_settlement_period
    ON settlement_batch (merchant_id, currency, period_start, period_end) WHERE status <> 'VOID';
CREATE INDEX idx_settlement_created ON settlement_batch (created_at DESC);

CREATE TABLE settlement_item
(
    id           BIGSERIAL   PRIMARY KEY,
    batch_id     VARCHAR(64) NOT NULL REFERENCES settlement_batch (id),
    entry_no     VARCHAR(64) NOT NULL,
    kind         VARCHAR(16) NOT NULL,
    amount_minor BIGINT      NOT NULL,
    currency     VARCHAR(3)  NOT NULL,
    occurred_at  TIMESTAMPTZ NOT NULL,
    -- 释放时间：批次作废时明细不删（要留证据），但凭证必须能重新结算，
    -- 所以「是否占用」看这一列，唯一索引也建在它为空的行上（ADR 0092 决策 2）
    released_at  TIMESTAMPTZ,
    CONSTRAINT ck_settlement_item_kind CHECK (kind IN ('PAYMENT', 'REFUND'))
);

-- 一张凭证同时只能被一份生效批次占用：唯一性放在 entry_no 上而不是 (batch_id, entry_no)，
-- 且只约束未释放的行——作废批次保留明细但放回凭证，数据库就是「同一笔钱不能付两遍」的最后一道防线
CREATE UNIQUE INDEX uk_settlement_item_entry ON settlement_item (entry_no) WHERE released_at IS NULL;
CREATE INDEX idx_settlement_item_batch ON settlement_item (batch_id);
