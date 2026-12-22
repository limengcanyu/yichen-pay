-- 结算出账（ADR 0093）：批次确认后登记一次资金流出，凭证号由批次号推导、天然幂等。
ALTER TABLE settlement_batch
    ADD COLUMN settled_at       TIMESTAMPTZ,
    ADD COLUMN journal_entry_no VARCHAR(64);

-- 状态机多一态：CONFIRMED → SETTLED（已出账）。CHECK 必须重建，PostgreSQL 不支持改约束内容
ALTER TABLE settlement_batch DROP CONSTRAINT ck_settlement_status;
ALTER TABLE settlement_batch
    ADD CONSTRAINT ck_settlement_status CHECK (status IN ('DRAFT', 'CONFIRMED', 'SETTLED', 'VOID'));

-- 出账后才能有结算时间；两者要么都有（净额 > 0 必有凭证），要么都没有
ALTER TABLE settlement_batch
    ADD CONSTRAINT ck_settlement_settled CHECK (
        (status = 'SETTLED' AND settled_at IS NOT NULL)
        OR (status <> 'SETTLED' AND settled_at IS NULL AND journal_entry_no IS NULL)
    );

-- 一张结算凭证只能属于一个批次：凭证号里带批次号，唯一索引挡住「同一个批次记两遍」
CREATE UNIQUE INDEX uk_settlement_entry_no ON settlement_batch (journal_entry_no) WHERE journal_entry_no IS NOT NULL;
