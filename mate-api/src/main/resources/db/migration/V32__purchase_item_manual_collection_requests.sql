-- MAT-61 운영자가 물품·용역 공고 한 건의 구매품목을 다시 수집하는 실행과 처리권을 보존한다.
CREATE TABLE bid_notice_purchase_item_manual_collection_requests (
    id BIGSERIAL PRIMARY KEY,
    manual_execution_id UUID NOT NULL,
    idempotency_key VARCHAR(250) NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    business_type VARCHAR(20) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    collection_run_id BIGINT NOT NULL,
    collection_target_id BIGINT NOT NULL,
    processing_token UUID,
    processing_started_at TIMESTAMPTZ,
    requested_by_principal VARCHAR(100) NOT NULL,
    requested_by_member_id BIGINT,
    completed_at TIMESTAMPTZ,
    last_error_code VARCHAR(100),
    last_error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_manual_execution UNIQUE (manual_execution_id),
    CONSTRAINT uq_bn_purchase_manual_idempotency UNIQUE (idempotency_key),
    CONSTRAINT uq_bn_purchase_manual_run UNIQUE (collection_run_id),
    CONSTRAINT uq_bn_purchase_manual_target UNIQUE (collection_target_id),
    CONSTRAINT fk_bn_purchase_manual_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_purchase_manual_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_purchase_manual_target FOREIGN KEY (collection_target_id) REFERENCES bid_notice_purchase_item_collection_targets(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_purchase_manual_member FOREIGN KEY (requested_by_member_id) REFERENCES members(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bn_purchase_manual_idempotency CHECK (btrim(idempotency_key) <> ''),
    CONSTRAINT chk_bn_purchase_manual_business CHECK (business_type IN ('GOODS', 'SERVICE')),
    CONSTRAINT chk_bn_purchase_manual_status CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'NO_DATA', 'FAILED')),
    CONSTRAINT chk_bn_purchase_manual_principal CHECK (btrim(requested_by_principal) <> ''),
    CONSTRAINT chk_bn_purchase_manual_lifecycle CHECK (
        (
            status = 'PENDING'
            AND processing_token IS NULL
            AND processing_started_at IS NULL
            AND completed_at IS NULL
            AND last_error_code IS NULL
            AND last_error_message IS NULL
        )
        OR (
            status = 'PROCESSING'
            AND processing_token IS NOT NULL
            AND processing_started_at IS NOT NULL
            AND completed_at IS NULL
            AND last_error_code IS NULL
            AND last_error_message IS NULL
        )
        OR (
            status IN ('SUCCEEDED', 'NO_DATA')
            AND processing_token IS NOT NULL
            AND processing_started_at IS NOT NULL
            AND completed_at IS NOT NULL
            AND last_error_code IS NULL
            AND last_error_message IS NULL
        )
        OR (
            status = 'FAILED'
            AND processing_token IS NOT NULL
            AND processing_started_at IS NOT NULL
            AND completed_at IS NOT NULL
            AND last_error_code IS NOT NULL
            AND btrim(last_error_code) <> ''
            AND last_error_message IS NOT NULL
            AND btrim(last_error_message) <> ''
        )
    )
);

CREATE UNIQUE INDEX uq_bn_purchase_manual_active_notice
    ON bid_notice_purchase_item_manual_collection_requests(bid_notice_id)
    WHERE status IN ('PENDING', 'PROCESSING');

CREATE INDEX idx_bn_purchase_manual_pending
    ON bid_notice_purchase_item_manual_collection_requests(status, created_at, id);

CREATE INDEX idx_bn_purchase_manual_stale
    ON bid_notice_purchase_item_manual_collection_requests(status, processing_started_at, id)
    WHERE status = 'PROCESSING';

-- 수동 원문은 여러 페이지일 수 있다. 요청 FK는 감사·명령 정합성에만 쓰고 Job finalizer fencing에는 쓰지 않는다.
ALTER TABLE bid_notice_purchase_item_source_payloads
    ADD COLUMN manual_collection_request_id BIGINT,
    ADD CONSTRAINT fk_bn_purchase_payload_manual_request
        FOREIGN KEY (manual_collection_request_id)
        REFERENCES bid_notice_purchase_item_manual_collection_requests(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT chk_bn_purchase_payload_manual_scope
        CHECK (manual_collection_request_id IS NULL OR query_type = 'BID_NOTICE_NO');

CREATE INDEX idx_bn_purchase_payload_manual_request
    ON bid_notice_purchase_item_source_payloads(manual_collection_request_id, page_no)
    WHERE manual_collection_request_id IS NOT NULL AND deleted_at IS NULL;
