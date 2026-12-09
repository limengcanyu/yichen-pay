-- 商户级 Webhook：每个商户独立 endpoint 与签名密钥，避免事件跨租户投递
CREATE TABLE merchant_webhook_config
(
    merchant_id VARCHAR(64)  PRIMARY KEY REFERENCES merchant (id),
    endpoint    VARCHAR(512) NOT NULL,
    secret      VARCHAR(256) NOT NULL,
    enabled     BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL
);

-- Outbox 事件补充商户维度作为投递路由键；存量事件为空时回退全局配置
ALTER TABLE outbox_event ADD COLUMN merchant_id VARCHAR(64);
CREATE INDEX idx_outbox_merchant_due ON outbox_event (merchant_id, status, next_attempt_at);
