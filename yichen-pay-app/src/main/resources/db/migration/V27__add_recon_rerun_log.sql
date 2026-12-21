CREATE TABLE recon_rerun_log
(
    id                   BIGSERIAL   PRIMARY KEY,
    previous_batch_id    VARCHAR(64) NOT NULL,
    new_batch_id         VARCHAR(64) NOT NULL,
    biz_date             DATE        NOT NULL,
    provider             VARCHAR(32) NOT NULL,
    previous_diff_count  INT         NOT NULL,
    diff_count           INT         NOT NULL,
    closed_count         INT         NOT NULL,
    opened_count         INT         NOT NULL,
    changed_count        INT         NOT NULL,
    unchanged_count      INT         NOT NULL,
    truncated            BOOLEAN     NOT NULL DEFAULT FALSE,
    operator             VARCHAR(128) NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_recon_rerun_counts CHECK (
        previous_diff_count >= 0 AND diff_count >= 0
            AND closed_count >= 0 AND opened_count >= 0
            AND changed_count >= 0 AND unchanged_count >= 0)
);

-- 批次号是纯历史值（旧批次已删、新批次下次重跑也会删），故意不加外键，见 ADR 0080
CREATE INDEX idx_recon_rerun_log_biz_date ON recon_rerun_log (biz_date DESC, created_at DESC);
