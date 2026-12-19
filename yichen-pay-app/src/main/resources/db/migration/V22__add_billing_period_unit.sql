-- 账期单位化（ADR 0049）：套餐从「等长天数」升级为「单位 + 长度」，等长天数改为 DAY 单位的一种。
-- 1) plan.period_days 重命名为 period_length，语义改为「周期数量」。
-- 2) plan 与 subscription 各加 period_unit；subscription 的两列可空，空表示存量订阅沿用当前账期长度等长平移。

ALTER TABLE plan RENAME COLUMN period_days TO period_length;
ALTER TABLE plan ADD COLUMN period_unit VARCHAR(10) NOT NULL DEFAULT 'DAY';

ALTER TABLE subscription ADD COLUMN period_unit VARCHAR(10);
ALTER TABLE subscription ADD COLUMN period_length INT;
ALTER TABLE subscription ADD COLUMN period_anchor_day INT;

ALTER TABLE plan DROP CONSTRAINT ck_plan_period;
ALTER TABLE plan ADD CONSTRAINT ck_plan_period CHECK (period_length > 0);
ALTER TABLE plan ADD CONSTRAINT ck_plan_period_unit CHECK (period_unit IN ('DAY', 'MONTH'));

ALTER TABLE subscription ADD CONSTRAINT ck_subscription_period_unit
    CHECK (period_unit IS NULL OR period_unit IN ('DAY', 'MONTH'));
ALTER TABLE subscription ADD CONSTRAINT ck_subscription_period_length
    CHECK (period_length IS NULL OR period_length > 0);
ALTER TABLE subscription ADD CONSTRAINT ck_subscription_period_pair
    CHECK ((period_unit IS NULL) = (period_length IS NULL));
ALTER TABLE subscription ADD CONSTRAINT ck_subscription_anchor_day
    CHECK (period_anchor_day IS NULL OR (period_anchor_day BETWEEN 1 AND 31));
ALTER TABLE subscription ADD CONSTRAINT ck_subscription_anchor_required
    CHECK (period_unit IS DISTINCT FROM 'MONTH' OR period_anchor_day IS NOT NULL);

COMMENT ON COLUMN plan.period_unit IS '账期单位：DAY 等长天数，MONTH 自然月';
COMMENT ON COLUMN plan.period_length IS '周期数量，随 period_unit 解释';
COMMENT ON COLUMN subscription.period_unit IS '建订阅时从套餐抄下的账期单位，空表示存量订阅按当前账期长度等长平移';
COMMENT ON COLUMN subscription.period_length IS '建订阅时从套餐抄下的周期数量';
COMMENT ON COLUMN subscription.period_anchor_day IS '自然月锚定日（1–31），避免 2 月钳制后永久漂移';
