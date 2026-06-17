CREATE TABLE bid_notice_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    source VARCHAR(30) NOT NULL,
    operation VARCHAR(100) NOT NULL,
    collection_mode VARCHAR(30) NOT NULL,
    request_key VARCHAR(200) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL,
    item_count INTEGER NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bid_notice_source_payload_request_key UNIQUE (request_key),
    CONSTRAINT chk_bid_notice_source_payload_item_count_non_negative CHECK (item_count >= 0)
);

CREATE INDEX idx_bn_source_payloads_operation
    ON bid_notice_source_payloads(operation);

CREATE INDEX idx_bn_source_payloads_status
    ON bid_notice_source_payloads(status);

CREATE INDEX idx_bn_source_payloads_fetched_at
    ON bid_notice_source_payloads(fetched_at);
