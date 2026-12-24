-- ADR 0124：补账凭证的红冲会给凭证号再套一层 JE-REVERSAL- 前缀，
-- `JE-REVERSAL-JE-MANUAL-<单号>` 很容易越过原来的 64 字符上限。
-- 红冲不引入新表、新列，只把凭证号的长度放宽到 128（纯放宽，向后兼容）。
ALTER TABLE journal_entry ALTER COLUMN entry_no TYPE VARCHAR(128);
ALTER TABLE journal_line ALTER COLUMN entry_no TYPE VARCHAR(128);
