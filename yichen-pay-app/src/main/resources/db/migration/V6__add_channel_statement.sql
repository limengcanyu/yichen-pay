-- 渠道资金流水持久化：对账不再依赖内存流水，重启后仍可复算历史业务日
CREATE TABLE channel_statement (
    id BIGSERIAL PRIMARY KEY,
    provider VARCHAR(64) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    biz_no VARCHAR(128) NOT NULL,
    amount_minor BIGINT NOT NULL,
    currency VARCHAR(8) NOT NULL,
    status VARCHAR(32) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_channel_statement_biz UNIQUE (provider, kind, biz_no),
    CONSTRAINT ck_channel_statement_amount CHECK (amount_minor > 0)
);

CREATE INDEX idx_channel_statement_range ON channel_statement (provider, occurred_at);
