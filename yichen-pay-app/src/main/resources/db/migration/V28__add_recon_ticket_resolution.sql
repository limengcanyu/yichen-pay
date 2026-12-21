-- 处置留痕（ADR 0081）：resolved_at 与 updated_at 解耦，updated_at 是「行最后被改」，resolved_at 是「这一刻被处理」
ALTER TABLE recon_diff_ticket
    ADD COLUMN resolved_by VARCHAR(128),
    ADD COLUMN resolved_at TIMESTAMPTZ;

-- 历史工单的处理人从审计回填：控制台一直把 RECON_TICKET_RESOLVE 连同 actor 记在 audit_log 里。
-- 取最早一条（LIMIT 1）：工单只允许 OPEN -> RESOLVED 一次，脏数据时「第一次处理」语义更对。
UPDATE recon_diff_ticket t
SET resolved_by = (SELECT a.actor
                   FROM audit_log a
                   WHERE a.target_type = 'RECON_TICKET'
                     AND a.target_id = t.id
                     AND a.action = 'RECON_TICKET_RESOLVE'
                   ORDER BY a.id
                   LIMIT 1)
WHERE t.status = 'RESOLVED';

-- 时间只能用 updated_at 近似：正常路径下它与审计同一事务同一时刻，而审计可能已被保留期清理（ADR 0026）
UPDATE recon_diff_ticket
SET resolved_at = updated_at
WHERE status = 'RESOLVED';

CREATE INDEX idx_recon_ticket_resolved ON recon_diff_ticket (resolved_by, resolved_at DESC);
