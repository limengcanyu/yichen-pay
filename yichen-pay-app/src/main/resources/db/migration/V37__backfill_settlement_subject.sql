-- ADR 0132：结算凭证纳入 subject_no。
--
-- 起因：ADR 0128 让凭证身份落在 subject_no 上，但结算出账 / 冲红两类留空，
-- 于是「按单取凭证家族」对结算批次要另走 settlement_batch.journal_entry_no，
-- 孤儿扫描的结算支也只能靠 substring 反解批次号。统一后结算凭证的 subject_no 写批次号。
--
-- 回填只填空值，脚本可重复执行；已有 subject_no 的行不动（更新过的凭证不被旧前缀规则覆盖）。
-- 前缀长度 + 1：JE-SETTLE- 10 字符、JE-UNSETTLE- 12 字符，与 V36 的写法一致。

UPDATE journal_entry
SET subject_no = substring(entry_no FROM 11)
WHERE subject_no IS NULL AND entry_no LIKE 'JE-SETTLE-%';

UPDATE journal_entry
SET subject_no = substring(entry_no FROM 13)
WHERE subject_no IS NULL AND entry_no LIKE 'JE-UNSETTLE-%';
