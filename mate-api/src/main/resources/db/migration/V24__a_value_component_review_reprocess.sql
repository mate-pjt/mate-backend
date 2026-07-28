-- MAT-41 Slice 5: A 구성항목 정의 검토와 제한된 재처리
CREATE EXTENSION IF NOT EXISTS btree_gist;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM bid_notice_a_value_components LIMIT 1) THEN
        RAISE EXCEPTION
            'V24 cannot backfill A component provenance safely: bid_notice_a_value_components is not empty';
    END IF;
END
$$;

ALTER TABLE bid_notice_a_value_components
    ADD COLUMN source_operation VARCHAR(50) NOT NULL,
    ADD COLUMN source_at TIMESTAMPTZ NOT NULL,
    ADD COLUMN source_item_index INTEGER NOT NULL,
    ADD CONSTRAINT chk_bid_notice_a_value_component_source_operation
        CHECK (source_operation IN ('BASE_AMOUNT', 'A_VALUE')),
    ADD CONSTRAINT chk_bid_notice_a_value_component_source_item_index
        CHECK (source_item_index >= 0);

ALTER TABLE bid_notice_a_value_component_definitions
    ADD CONSTRAINT chk_a_component_definition_code_format
        CHECK (
            component_code IS NULL
            OR component_code ~ '^[A-Z][A-Z0-9_]{0,99}$'
        ),
    ADD CONSTRAINT ex_a_component_definition_approved_field_period
        EXCLUDE USING gist (
            source_amount_field WITH =,
            tstzrange(effective_from, effective_to, '[)') WITH &&
        )
        WHERE (review_status = 'APPROVED'),
    ADD CONSTRAINT ex_a_component_definition_approved_code_period
        EXCLUDE USING gist (
            component_code WITH =,
            tstzrange(effective_from, effective_to, '[)') WITH &&
        )
        WHERE (review_status = 'APPROVED' AND component_code IS NOT NULL);

CREATE OR REPLACE FUNCTION prevent_approved_a_component_code_change()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.review_status = 'APPROVED'
       AND NEW.component_code IS DISTINCT FROM OLD.component_code THEN
        RAISE EXCEPTION 'approved A component code cannot be changed';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_prevent_approved_a_component_code_change
    BEFORE UPDATE ON bid_notice_a_value_component_definitions
    FOR EACH ROW
    EXECUTE FUNCTION prevent_approved_a_component_code_change();

ALTER TABLE bid_notice_a_value_component_reprocess_requests
    ADD COLUMN error_code VARCHAR(100),
    ADD COLUMN consecutive_failure_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at TIMESTAMPTZ,
    ADD CONSTRAINT uq_a_component_reprocess_definition UNIQUE (component_definition_id),
    ADD CONSTRAINT chk_a_component_reprocess_consecutive_failure_count
        CHECK (consecutive_failure_count >= 0),
    ADD CONSTRAINT chk_a_component_reprocess_lifecycle
        CHECK (
            (
                status IN ('PENDING', 'COMPLETED')
                AND consecutive_failure_count = 0
                AND error_code IS NULL
                AND error_message IS NULL
                AND next_retry_at IS NULL
            )
            OR
            (
                status = 'PROCESSING'
                AND consecutive_failure_count = 0
                AND error_code IS NULL
                AND error_message IS NULL
                AND next_retry_at IS NULL
            )
            OR
            (
                status = 'PROCESSING'
                AND consecutive_failure_count BETWEEN 1 AND 4
                AND error_code IS NOT NULL
                AND btrim(error_code) <> ''
                AND error_message IS NOT NULL
                AND btrim(error_message) <> ''
                AND next_retry_at IS NOT NULL
            )
            OR
            (
                status = 'FAILED'
                AND error_code = 'RETRY_EXHAUSTED'
                AND consecutive_failure_count = 5
                AND error_message IS NOT NULL
                AND btrim(error_message) <> ''
                AND next_retry_at IS NULL
            )
            OR
            (
                status = 'FAILED'
                AND error_code IS NOT NULL
                AND btrim(error_code) <> ''
                AND error_code <> 'RETRY_EXHAUSTED'
                AND consecutive_failure_count BETWEEN 0 AND 4
                AND error_message IS NOT NULL
                AND btrim(error_message) <> ''
                AND next_retry_at IS NULL
            )
        );

CREATE INDEX idx_a_component_reprocess_retry
    ON bid_notice_a_value_component_reprocess_requests(next_retry_at, id)
    WHERE status = 'PROCESSING' AND next_retry_at IS NOT NULL;

CREATE TABLE bid_notice_a_value_component_reprocess_failures (
    id BIGSERIAL PRIMARY KEY,
    reprocess_request_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_a_component_reprocess_failure_item
        UNIQUE (reprocess_request_id, source_payload_id, item_index),
    CONSTRAINT fk_a_component_reprocess_failure_request
        FOREIGN KEY (reprocess_request_id)
        REFERENCES bid_notice_a_value_component_reprocess_requests(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_a_component_reprocess_failure_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_a_component_reprocess_failure_item_non_negative
        CHECK (item_index >= 0),
    CONSTRAINT chk_a_component_reprocess_failure_code_not_blank
        CHECK (btrim(error_code) <> ''),
    CONSTRAINT chk_a_component_reprocess_failure_message_not_blank
        CHECK (btrim(error_message) <> '')
);
