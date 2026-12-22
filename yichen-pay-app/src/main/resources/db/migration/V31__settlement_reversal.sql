-- 结算冲红（ADR 0095）：出账之后唯一允许的纠错方式是反向凭证，绝不修改历史分录。
ALTER TABLE settlement_batch
    ADD COLUMN reversed_at        TIMESTAMPTZ,
    ADD COLUMN reversal_entry_no  VARCHAR(64),
    ADD COLUMN reversal_reason    VARCHAR(512);

-- 状态机多一态：SETTLED → REVERSED（已冲红）。CHECK 必须重建，PostgreSQL 不支持改约束内容
ALTER TABLE settlement_batch DROP CONSTRAINT ck_settlement_status;
ALTER TABLE settlement_batch
    ADD CONSTRAINT ck_settlement_status CHECK (status IN ('DRAFT', 'CONFIRMED', 'SETTLED', 'REVERSED', 'VOID'));

-- 已出账：有结算时间、无冲红字段；已冲红：结算时间与冲红时间/原因都在，反向凭证号可空（净额为零没有凭证）；
-- 其余状态：动钱的字段必须全空
ALTER TABLE settlement_batch DROP CONSTRAINT ck_settlement_settled;
ALTER TABLE settlement_batch
    ADD CONSTRAINT ck_settlement_settled CHECK (
        (status = 'SETTLED' AND settled_at IS NOT NULL
            AND reversed_at IS NULL AND reversal_entry_no IS NULL AND reversal_reason IS NULL)
        OR (status = 'REVERSED' AND settled_at IS NOT NULL
            AND reversed_at IS NOT NULL AND reversal_reason IS NOT NULL)
        OR (status NOT IN ('SETTLED', 'REVERSED') AND settled_at IS NULL AND journal_entry_no IS NULL
            AND reversed_at IS NULL AND reversal_entry_no IS NULL AND reversal_reason IS NULL)
    );

-- 冲红之后区间不该再被占着：否则修数只能换区间去凑，反而制造两段对不上的账（ADR 0095 决策 4）
DROP INDEX uk_settlement_period;
CREATE UNIQUE INDEX uk_settlement_period
    ON settlement_batch (merchant_id, currency, period_start, period_end)
    WHERE status NOT IN ('VOID', 'REVERSED');

-- 一张冲红凭证只能属于一个批次：与 uk_settlement_entry_no 同一道理
CREATE UNIQUE INDEX uk_settlement_reversal_entry_no
    ON settlement_batch (reversal_entry_no) WHERE reversal_entry_no IS NOT NULL;
