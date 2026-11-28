CREATE TABLE IF NOT EXISTS purchase_receipt (
    id           bigserial PRIMARY KEY,
    order_id     bigint       NOT NULL REFERENCES purchase_order (id),
    receipt_key  varchar(64),
    request_hash char(64),
    received_at  timestamp    NOT NULL,
    received_by  bigint,
    order_status smallint     NOT NULL CHECK (order_status IN (30, 40)),
    batches      jsonb        NOT NULL CHECK (jsonb_typeof(batches) = 'array'),
    CHECK ((receipt_key IS NULL) = (request_hash IS NULL)),
    UNIQUE (order_id, receipt_key)
);
CREATE INDEX IF NOT EXISTS idx_purchase_receipt_history ON purchase_receipt (order_id, id DESC);
COMMENT ON TABLE purchase_receipt IS '收货记录：按次保存各批次的入库数量、退回原因和生成的器材编号';
