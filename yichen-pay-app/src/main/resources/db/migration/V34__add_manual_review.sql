-- 悬置单的人工结案标记（ADR 0119）：记录「人已经核对过渠道，别再催」，不动单据状态。
-- target_type 只有两种：PAYMENT（payment_order）、REFUND（refund_order）；
-- 普通支付悬置与扣款未知共用 PAYMENT，二者靠 payment_order.invoice_id 天然互斥区分。
CREATE TABLE manual_review (
    id            BIGSERIAL PRIMARY KEY,
    target_type   VARCHAR(16) NOT NULL,
    target_id     VARCHAR(64) NOT NULL,
    conclusion    VARCHAR(32) NOT NULL,
    note          VARCHAR(512) NOT NULL DEFAULT '',
    actor         VARCHAR(128) NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL,
    revoked_at    TIMESTAMPTZ,
    revoked_by    VARCHAR(128),
    revoke_reason VARCHAR(512),
    CONSTRAINT ck_manual_review_target_type CHECK (target_type IN ('PAYMENT', 'REFUND')),
    CONSTRAINT ck_manual_review_conclusion CHECK (conclusion IN
        ('CHANNEL_CONFIRMED', 'CHANNEL_ABSENT', 'MANUAL_SETTLED', 'OTHER')),
    -- 撤销三列要么一起有、要么一起无，避免半撤状态
    CONSTRAINT ck_manual_review_revoke CHECK (
        (revoked_at IS NULL AND revoked_by IS NULL AND revoke_reason IS NULL)
        OR (revoked_at IS NOT NULL AND revoked_by IS NOT NULL))
);

-- 同一张单只能有一条生效结案；撤销后可再结案（历史行保留）
CREATE UNIQUE INDEX uk_manual_review_active
    ON manual_review (target_type, target_id) WHERE revoked_at IS NULL;
CREATE INDEX idx_manual_review_target
    ON manual_review (target_type, target_id, created_at DESC);
CREATE INDEX idx_manual_review_created
    ON manual_review (created_at DESC);
