-- 운영자가 특정 공고의 기초금액 또는 A 값을 일회성으로 다시 수집하도록 요청한 실행을 보존한다.
CREATE TABLE bid_notice_base_amount_manual_collection_requests (
    id BIGSERIAL PRIMARY KEY,
    manual_execution_id UUID NOT NULL,
    idempotency_key VARCHAR(250) NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    collection_run_id BIGINT NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    processing_job_id BIGINT,
    processing_token UUID,
    processing_started_at TIMESTAMPTZ,
    requested_by_principal VARCHAR(100) NOT NULL,
    requested_by_member_id BIGINT,
    completed_at TIMESTAMPTZ,
    last_error_code VARCHAR(100),
    last_error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_base_amount_manual_execution_id
        UNIQUE (manual_execution_id),
    CONSTRAINT uq_bn_base_amount_manual_idempotency_key
        UNIQUE (idempotency_key),
    CONSTRAINT uq_bn_base_amount_manual_collection_run
        UNIQUE (collection_run_id),
    CONSTRAINT uq_bn_base_amount_manual_request_key
        UNIQUE (request_key),
    CONSTRAINT uq_bn_base_amount_manual_processing_job
        UNIQUE (processing_job_id),
    CONSTRAINT fk_bn_base_amount_manual_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_manual_collection_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_manual_processing_job
        FOREIGN KEY (processing_job_id)
        REFERENCES nara_source_payload_processing_jobs(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_manual_requested_member
        FOREIGN KEY (requested_by_member_id)
        REFERENCES members(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bn_base_amount_manual_idempotency_key
        CHECK (btrim(idempotency_key) <> ''),
    CONSTRAINT chk_bn_base_amount_manual_target_type
        CHECK (target_type IN ('BASE_AMOUNT', 'A_VALUE')),
    CONSTRAINT chk_bn_base_amount_manual_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'SUCCEEDED', 'NO_DATA', 'FAILED')),
    CONSTRAINT chk_bn_base_amount_manual_request_key
        CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_base_amount_manual_requested_principal
        CHECK (btrim(requested_by_principal) <> ''),
    CONSTRAINT chk_bn_base_amount_manual_lifecycle
        CHECK (
            (
                status = 'PENDING'
                AND processing_job_id IS NULL
                AND processing_token IS NULL
                AND processing_started_at IS NULL
                AND completed_at IS NULL
                AND last_error_code IS NULL
                AND last_error_message IS NULL
            )
            OR
            (
                status = 'PROCESSING'
                AND processing_token IS NOT NULL
                AND processing_started_at IS NOT NULL
                AND completed_at IS NULL
                AND last_error_code IS NULL
                AND last_error_message IS NULL
            )
            OR
            (
                status IN ('SUCCEEDED', 'NO_DATA')
                AND processing_job_id IS NOT NULL
                AND processing_token IS NOT NULL
                AND processing_started_at IS NOT NULL
                AND completed_at IS NOT NULL
                AND last_error_code IS NULL
                AND last_error_message IS NULL
            )
            OR
            (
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

-- 같은 공고와 대상의 활성 수동 실행은 하나만 허용한다.
CREATE UNIQUE INDEX uq_bn_base_amount_manual_active_target
    ON bid_notice_base_amount_manual_collection_requests(bid_notice_id, target_type)
    WHERE status IN ('PENDING', 'PROCESSING');

CREATE INDEX idx_bn_base_amount_manual_pending
    ON bid_notice_base_amount_manual_collection_requests(status, created_at, id);

CREATE INDEX idx_bn_base_amount_manual_stale_processing
    ON bid_notice_base_amount_manual_collection_requests(status, processing_started_at, id)
    WHERE status = 'PROCESSING';

-- 자동 원문은 NULL이고 수동 원문만 자신을 생성한 수동 요청과 일대일로 연결한다.
ALTER TABLE bid_notice_base_amount_source_payloads
    ADD COLUMN manual_collection_request_id BIGINT,
    ADD CONSTRAINT fk_bn_base_amount_payload_manual_request
        FOREIGN KEY (manual_collection_request_id)
        REFERENCES bid_notice_base_amount_manual_collection_requests(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT uq_bn_base_amount_payload_manual_request
        UNIQUE (manual_collection_request_id);
