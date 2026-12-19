-- M42-2 换套餐：待生效变更（ADR 0051）
-- 订阅换套餐在 TRIALING 立即生效，在 ACTIVE 登记为下一账期生效；登记时价格已快照，期末直接按快照切换。
ALTER TABLE subscription ADD COLUMN pending_plan_code VARCHAR(64);
ALTER TABLE subscription ADD COLUMN pending_amount_minor BIGINT;
ALTER TABLE subscription ADD COLUMN pending_plan_price_id VARCHAR(64);

ALTER TABLE subscription
    ADD CONSTRAINT fk_subscription_pending_plan_price
    FOREIGN KEY (pending_plan_price_id) REFERENCES plan_price (id);

ALTER TABLE subscription
    ADD CONSTRAINT ck_subscription_pending_plan_pair
    CHECK ((pending_plan_code IS NULL) = (pending_amount_minor IS NULL));

ALTER TABLE subscription
    ADD CONSTRAINT ck_subscription_pending_amount
    CHECK (pending_amount_minor IS NULL OR pending_amount_minor > 0);

COMMENT ON COLUMN subscription.pending_plan_code IS '待生效套餐编码，ACTIVE 换套餐下一账期生效（ADR 0051）';
COMMENT ON COLUMN subscription.pending_amount_minor IS '待生效每期金额，登记时的价格快照';
COMMENT ON COLUMN subscription.pending_plan_price_id IS '待生效金额来源的价目版本';
