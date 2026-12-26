-- 状态值域上锁（ADR 0174）：支付单与退款单是 V1 的元老表，状态列一直裸着没有 CHECK。
-- 同期及之后建的 11 张表全部带 ck_*_status，最贵的这两张反而可以写入任意字符串。
-- 取值与 PaymentStatus / RefundStatus 枚举完全一致，由 check_status_literals.py 的 R1 双向守卫。
-- 刻意不用 NOT VALID：历史库若已有非法值，升级应当失败而不是静默保留脏状态。
ALTER TABLE payment_order
    ADD CONSTRAINT ck_payment_status
        CHECK (status IN ('CREATED', 'PAYING', 'SUCCEEDED', 'FAILED',
                          'REFUNDING', 'PARTIALLY_REFUNDED', 'REFUNDED', 'CLOSED'));

ALTER TABLE refund_order
    ADD CONSTRAINT ck_refund_status
        CHECK (status IN ('CREATED', 'PROCESSING', 'SUCCEEDED', 'FAILED'));
