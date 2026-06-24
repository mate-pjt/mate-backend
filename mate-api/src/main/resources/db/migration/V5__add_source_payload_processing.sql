ALTER TABLE bid_notice_source_payloads
    ADD COLUMN processing_token UUID,
    ADD COLUMN processing_started_at TIMESTAMPTZ,
    ADD COLUMN processing_attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at TIMESTAMPTZ,
    ADD COLUMN succeeded_item_count INTEGER,
    ADD COLUMN failed_item_count INTEGER;

UPDATE bid_notice_source_payloads
SET succeeded_item_count = item_count,
    failed_item_count = 0
WHERE status = 'PROCESSED'
  AND succeeded_item_count IS NULL
  AND failed_item_count IS NULL;

ALTER TABLE bid_notice_source_payloads
    ADD CONSTRAINT chk_bn_source_payload_status
        CHECK (status IN ('RECEIVED', 'PROCESSING', 'RETRY_WAIT', 'PROCESSED', 'PROCESSED_WITH_ERRORS', 'FAILED')),
    ADD CONSTRAINT chk_bn_source_payload_processing_attempt_count_non_negative
        CHECK (processing_attempt_count >= 0),
    ADD CONSTRAINT chk_bn_source_payload_succeeded_item_count_non_negative
        CHECK (succeeded_item_count IS NULL OR succeeded_item_count >= 0),
    ADD CONSTRAINT chk_bn_source_payload_failed_item_count_non_negative
        CHECK (failed_item_count IS NULL OR failed_item_count >= 0),
    ADD CONSTRAINT chk_bn_source_payload_processing_has_token
        CHECK (status <> 'PROCESSING' OR (processing_token IS NOT NULL AND processing_started_at IS NOT NULL)),
    ADD CONSTRAINT chk_bn_source_payload_retry_wait_has_next_retry_at
        CHECK (status <> 'RETRY_WAIT' OR next_retry_at IS NOT NULL),
    ADD CONSTRAINT chk_bn_source_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PROCESSED_WITH_ERRORS')
            OR (
                succeeded_item_count IS NOT NULL
                AND failed_item_count IS NOT NULL
                AND item_count = succeeded_item_count + failed_item_count
            )
        );

CREATE INDEX idx_bn_source_payloads_next_retry_at
    ON bid_notice_source_payloads(next_retry_at)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_source_payloads_processing_started_at
    ON bid_notice_source_payloads(processing_started_at)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_source_payload_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    source_item_key VARCHAR(200),
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_source_payload_failures_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_source_payloads(id),
    CONSTRAINT uq_bn_source_payload_failures_source_item
        UNIQUE (source_payload_id, item_index),
    CONSTRAINT chk_bn_source_payload_failures_item_index_non_negative
        CHECK (item_index >= 0),
    CONSTRAINT chk_bn_source_payload_failures_resolution_status
        CHECK (resolution_status IN ('OPEN', 'RESOLVED', 'IGNORED'))
);

CREATE INDEX idx_bn_source_payload_failures_source_payload_id
    ON bid_notice_source_payload_failures(source_payload_id);

CREATE INDEX idx_bn_source_payload_failures_resolution_status
    ON bid_notice_source_payload_failures(resolution_status);
