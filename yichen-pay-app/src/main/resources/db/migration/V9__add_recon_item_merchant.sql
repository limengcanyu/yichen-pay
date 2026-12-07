-- 对账数据商户化：批次仍是平台维度，明细记录归属商户，控制台按商户查看自己的切片
ALTER TABLE recon_item ADD COLUMN merchant_id VARCHAR(64) REFERENCES merchant (id);

CREATE INDEX idx_recon_item_merchant_batch ON recon_item (merchant_id, batch_id);
