ALTER TABLE outbox_event ADD COLUMN claimed_at TIMESTAMPTZ;

CREATE INDEX idx_outbox_sending ON outbox_event (status, claimed_at);
