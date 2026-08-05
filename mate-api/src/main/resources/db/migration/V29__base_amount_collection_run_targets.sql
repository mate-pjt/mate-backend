-- 자동 단건 재확인 Run이 실제로 선택한 대상을 immutable snapshot으로 보존한다.
CREATE TABLE bid_notice_base_amount_collection_run_targets (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    selected_next_check_at TIMESTAMPTZ NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    source_payload_id BIGINT,
    external_failure_event_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_base_amount_run_target
        UNIQUE (collection_run_id, bid_notice_id, target_type),
    CONSTRAINT uq_bn_base_amount_run_target_request_key
        UNIQUE (request_key),
    CONSTRAINT fk_bn_base_amount_run_target_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_run_target_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_run_target_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_run_target_external_failure
        FOREIGN KEY (external_failure_event_id)
        REFERENCES bid_notice_base_amount_collection_failure_events(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bn_base_amount_run_target_type
        CHECK (target_type IN ('BASE_AMOUNT', 'A_VALUE')),
    CONSTRAINT chk_bn_base_amount_run_target_request_key
        CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_base_amount_run_target_outcome
        CHECK (source_payload_id IS NULL OR external_failure_event_id IS NULL)
);

CREATE UNIQUE INDEX uq_bn_base_amount_run_target_payload
    ON bid_notice_base_amount_collection_run_targets(source_payload_id)
    WHERE source_payload_id IS NOT NULL;

CREATE UNIQUE INDEX uq_bn_base_amount_run_target_external_failure
    ON bid_notice_base_amount_collection_run_targets(external_failure_event_id)
    WHERE external_failure_event_id IS NOT NULL;

CREATE INDEX idx_bn_base_amount_run_target_active_lookup
    ON bid_notice_base_amount_collection_run_targets(
        bid_notice_id,
        target_type,
        collection_run_id
    );
