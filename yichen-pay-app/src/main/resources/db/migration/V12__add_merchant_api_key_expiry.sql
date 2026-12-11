-- 商户 API Key 有效期：为空表示长期有效；过期密钥由 ApiKeyFilter 拒绝
ALTER TABLE merchant_api_key ADD COLUMN expires_at TIMESTAMPTZ;
