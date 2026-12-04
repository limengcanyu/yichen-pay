CREATE TABLE payment_order
(
    id               VARCHAR(64)  PRIMARY KEY,
    merchant_order_no VARCHAR(64) NOT NULL,
    idempotency_key  VARCHAR(128) NOT NULL,
    amount_minor     BIGINT       NOT NULL,
    currency         VARCHAR(3)   NOT NULL,
    status           VARCHAR(32)  NOT NULL,
    provider         VARCHAR(32),
    channel_trade_no VARCHAR(128),
    refunded_minor   BIGINT       NOT NULL DEFAULT 0,
    failure_reason   VARCHAR(512),
    created_at       TIMESTAMPTZ  NOT NULL,
    updated_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_payment_idem UNIQUE (merchant_order_no, idempotency_key),
    CONSTRAINT ck_payment_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_payment_refunded CHECK (refunded_minor >= 0 AND refunded_minor <= amount_minor)
);

CREATE INDEX idx_payment_status ON payment_order (status);
CREATE INDEX idx_payment_channel_trade_no ON payment_order (channel_trade_no);

CREATE TABLE refund_order
(
    id                VARCHAR(64)  PRIMARY KEY,
    payment_order_id  VARCHAR(64)  NOT NULL REFERENCES payment_order (id),
    idempotency_key   VARCHAR(128) NOT NULL,
    amount_minor      BIGINT       NOT NULL,
    currency          VARCHAR(3)   NOT NULL,
    status            VARCHAR(32)  NOT NULL,
    channel_refund_no VARCHAR(128),
    failure_reason    VARCHAR(512),
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_refund_idem UNIQUE (payment_order_id, idempotency_key),
    CONSTRAINT ck_refund_amount CHECK (amount_minor > 0)
);

CREATE INDEX idx_refund_payment ON refund_order (payment_order_id);

CREATE TABLE journal_entry
(
    entry_no    VARCHAR(64) PRIMARY KEY,
    occurred_at TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL
);

CREATE TABLE journal_line
(
    id           BIGSERIAL    PRIMARY KEY,
    entry_no     VARCHAR(64)  NOT NULL REFERENCES journal_entry (entry_no),
    account_code VARCHAR(64)  NOT NULL,
    direction    VARCHAR(8)   NOT NULL,
    amount_minor BIGINT       NOT NULL,
    currency     VARCHAR(3)   NOT NULL,
    CONSTRAINT ck_line_amount CHECK (amount_minor > 0),
    CONSTRAINT ck_line_direction CHECK (direction IN ('DEBIT', 'CREDIT'))
);

CREATE INDEX idx_journal_line_entry ON journal_line (entry_no);
