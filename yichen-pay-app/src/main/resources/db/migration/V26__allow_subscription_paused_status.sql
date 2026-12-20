-- 订阅新增 PAUSED 状态（ADR 0057）：重建状态检查约束。V14 的约束只允许四态。
ALTER TABLE subscription DROP CONSTRAINT ck_subscription_status;
ALTER TABLE subscription
    ADD CONSTRAINT ck_subscription_status
        CHECK (status IN ('TRIALING', 'ACTIVE', 'PAUSED', 'PAST_DUE', 'CANCELED'));
