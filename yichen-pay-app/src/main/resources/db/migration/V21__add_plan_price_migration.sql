-- 存量订阅迁移到新价目（ADR 0047）。
-- 批次表回答「谁在什么时候把哪个套餐从哪一版迁到哪一版、迁了几条跳了几条」，
-- item 表逐订阅记前后金额，只增不改，用于事后追查与线下回滚参考。
CREATE TABLE plan_price_migration (
    id              VARCHAR(64) PRIMARY KEY,
    plan_id         VARCHAR(64) NOT NULL,
    from_price_id   VARCHAR(64) NOT NULL,
    to_price_id     VARCHAR(64) NOT NULL,
    merchant_id     VARCHAR(64) NOT NULL,
    migrated_count  INT         NOT NULL DEFAULT 0,
    skipped_count   INT         NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_migration_plan FOREIGN KEY (plan_id) REFERENCES plan (id),
    CONSTRAINT fk_migration_from_price FOREIGN KEY (from_price_id) REFERENCES plan_price (id),
    CONSTRAINT fk_migration_to_price FOREIGN KEY (to_price_id) REFERENCES plan_price (id),
    CONSTRAINT ck_migration_counts CHECK (migrated_count >= 0 AND skipped_count >= 0)
);

CREATE INDEX idx_migration_plan ON plan_price_migration (plan_id, created_at DESC);

CREATE TABLE plan_price_migration_item (
    id                   VARCHAR(64) PRIMARY KEY,
    migration_id         VARCHAR(64) NOT NULL,
    subscription_id      VARCHAR(64) NOT NULL,
    previous_amount_minor BIGINT     NOT NULL,
    new_amount_minor     BIGINT      NOT NULL,
    created_at           TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_migration_item_migration FOREIGN KEY (migration_id) REFERENCES plan_price_migration (id),
    CONSTRAINT fk_migration_item_subscription FOREIGN KEY (subscription_id) REFERENCES subscription (id)
);

CREATE INDEX idx_migration_item_migration ON plan_price_migration_item (migration_id, created_at);
