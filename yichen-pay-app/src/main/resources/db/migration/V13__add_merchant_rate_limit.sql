-- 商户独立配额：为空表示跟随 yichen.rate-limit.merchant-requests-per-minute
ALTER TABLE merchant ADD COLUMN rate_limit_per_minute INTEGER;
