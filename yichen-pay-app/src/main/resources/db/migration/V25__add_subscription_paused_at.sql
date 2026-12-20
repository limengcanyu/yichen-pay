-- 订阅暂停起点：恢复时按暂停时长顺延账期（ADR 0057）。
ALTER TABLE subscription ADD COLUMN paused_at TIMESTAMPTZ;
