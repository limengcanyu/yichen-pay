CREATE TABLE recon_batch
(
    id            VARCHAR(64) PRIMARY KEY,
    biz_date      DATE        NOT NULL,
    provider      VARCHAR(32) NOT NULL,
    status        VARCHAR(16) NOT NULL,
    total_count   INT         NOT NULL,
    matched_count INT         NOT NULL,
    diff_count    INT         NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    completed_at  TIMESTAMPTZ,
    CONSTRAINT uk_recon_batch UNIQUE (biz_date, provider),
    CONSTRAINT ck_recon_batch_status CHECK (status IN ('COMPLETED', 'FAILED')),
    CONSTRAINT ck_recon_batch_counts CHECK (
        total_count >= 0 AND matched_count >= 0 AND diff_count >= 0
            AND matched_count + diff_count = total_count)
);

CREATE TABLE recon_item
(
    id                   BIGSERIAL    PRIMARY KEY,
    batch_id             VARCHAR(64)  NOT NULL REFERENCES recon_batch (id),
    kind                 VARCHAR(16)  NOT NULL,
    biz_no               VARCHAR(128) NOT NULL,
    local_amount_minor   BIGINT,
    channel_amount_minor BIGINT,
    local_status         VARCHAR(32),
    channel_status       VARCHAR(32),
    currency             VARCHAR(3),
    diff_type            VARCHAR(32)  NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_recon_item_kind CHECK (kind IN ('PAYMENT', 'REFUND')),
    CONSTRAINT ck_recon_item_diff CHECK (diff_type IN (
        'MATCHED', 'LOCAL_ONLY', 'CHANNEL_ONLY', 'AMOUNT_MISMATCH', 'STATUS_MISMATCH'))
);

CREATE INDEX idx_recon_item_batch ON recon_item (batch_id);

CREATE TABLE recon_diff_ticket
(
    id            VARCHAR(64) PRIMARY KEY,
    batch_id      VARCHAR(64) NOT NULL REFERENCES recon_batch (id),
    recon_item_id BIGINT      NOT NULL REFERENCES recon_item (id),
    diff_type     VARCHAR(32) NOT NULL,
    status        VARCHAR(16) NOT NULL,
    remark        VARCHAR(512),
    created_at    TIMESTAMPTZ NOT NULL,
    updated_at    TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_recon_ticket_status CHECK (status IN ('OPEN', 'RESOLVED'))
);

CREATE INDEX idx_recon_ticket_batch ON recon_diff_ticket (batch_id);
