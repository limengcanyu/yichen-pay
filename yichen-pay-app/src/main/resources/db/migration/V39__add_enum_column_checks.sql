-- M127（ADR 0175）：把 status 之外的三处裸枚举列补上 CHECK，值域钉在库里。
--
-- 为什么现在补：这三列都有明确的本地值域与唯一写入点，却只有列定义没有约束
-- （M126 的 check 脚本一扩到 status 之外就把它们报了出来）。不加 NOT VALID：
-- 历史脏值应该让迁移失败，而不是被静默放行——与 V38 同一条取舍。

-- 渠道流水类型：写入点只有 JdbcChannelStatementRepository 的 record.kind().name()，
-- 枚举 ChannelStatementPort.Kind 就两个取值
ALTER TABLE channel_statement
    ADD CONSTRAINT ck_channel_statement_kind
        CHECK (kind IN ('PAYMENT', 'REFUND'));

-- 差异工单的类型由对账明细抄写（ReconciliationServiceImpl 建工单时取 item.diffType()），
-- 域必须与 recon_item.diff_type 完全相同：少一个取值工单建不出来，多一个取值报表不认
ALTER TABLE recon_diff_ticket
    ADD CONSTRAINT ck_recon_ticket_diff
        CHECK (diff_type IN ('MATCHED', 'LOCAL_ONLY', 'CHANNEL_ONLY', 'AMOUNT_MISMATCH', 'STATUS_MISMATCH'));

-- 月报行的批次状态是运行时子集：SettlementMonthlyQuery 只取 settled_at / reversed_at
-- 落在当月内的结算批次，DRAFT / CONFIRMED / VOID 的批次没有出账时间，进不了月报
ALTER TABLE settlement_month_statement_item
    ADD CONSTRAINT ck_settlement_month_statement_item_batch_status
        CHECK (batch_status IN ('SETTLED', 'REVERSED'));
