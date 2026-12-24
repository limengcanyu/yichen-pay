-- ADR 0128：凭证的身份落在 subject_no 上，不再靠凭证号 LIKE / substring 反推。
--
-- 起因：补账要允许「红冲之后重新补账」，同一张业务单在账上会有多张人工凭证
-- （JE-MANUAL-<单号>、…#2、…#3），于是一批精确匹配凭证号的 join 与 substring 反解
-- 全部失效。主题单号显式落列后，按 subject_no 取家族即可，凭证号只保留人读前缀。
ALTER TABLE journal_entry ADD COLUMN subject_no VARCHAR(64);

-- 回填存量：三类业务凭证取前缀之后的单号（前缀长度：JE-PAY- 7、JE-REFUND- 10、JE-MANUAL- 10）
UPDATE journal_entry
SET subject_no = substring(entry_no FROM 8)
WHERE subject_no IS NULL AND entry_no LIKE 'JE-PAY-%';

UPDATE journal_entry
SET subject_no = substring(entry_no FROM 11)
WHERE subject_no IS NULL AND entry_no LIKE 'JE-REFUND-%';

UPDATE journal_entry
SET subject_no = substring(entry_no FROM 11)
WHERE subject_no IS NULL AND entry_no LIKE 'JE-MANUAL-%';

-- 红冲凭证照抄原凭证的 subject_no（JE-REVERSAL- 12 字符），
-- 这样「按单号取家族」天然把红冲也取回来，净额口径不需要额外 join。
UPDATE journal_entry r
SET subject_no = o.subject_no
FROM journal_entry o
WHERE r.subject_no IS NULL
  AND r.entry_no LIKE 'JE-REVERSAL-%'
  AND o.entry_no = substring(r.entry_no FROM 13);

-- 结算凭证（JE-PAYOUT- / JE-UNSETTLE-）不属业务单，subject_no 留空。
CREATE INDEX idx_journal_entry_subject ON journal_entry (subject_no) WHERE subject_no IS NOT NULL;
