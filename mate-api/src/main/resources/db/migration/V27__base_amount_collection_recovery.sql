-- 기초금액/A 자동 단건 재확인의 기술 실패 상태를 업무 공개 상태와 분리한다.
CREATE TABLE bid_notice_base_amount_collection_target_states (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    technical_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    consecutive_failure_count INTEGER NOT NULL DEFAULT 0,
    technical_retry_at TIMESTAMPTZ,
    last_failure_at TIMESTAMPTZ,
    last_failure_code VARCHAR(100),
    last_failure_message VARCHAR(1000),
    last_failure_request_key VARCHAR(250),
    needs_review_at TIMESTAMPTZ,
    last_resumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_base_amount_target_state_notice_type
        UNIQUE (bid_notice_id, target_type),
    CONSTRAINT fk_bn_base_amount_target_state_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE CASCADE,
    CONSTRAINT chk_bn_base_amount_target_state_type
        CHECK (target_type IN ('BASE_AMOUNT', 'A_VALUE')),
    CONSTRAINT chk_bn_base_amount_target_state_status
        CHECK (technical_status IN ('ACTIVE', 'NEEDS_REVIEW')),
    CONSTRAINT chk_bn_base_amount_target_state_failure_count
        CHECK (consecutive_failure_count >= 0),
    CONSTRAINT chk_bn_base_amount_target_state_lifecycle
        CHECK (
            (
                technical_status = 'ACTIVE'
                AND consecutive_failure_count BETWEEN 0 AND 3
                AND (
                    (consecutive_failure_count = 0 AND technical_retry_at IS NULL)
                    OR
                    (consecutive_failure_count BETWEEN 1 AND 3 AND technical_retry_at IS NOT NULL)
                )
                AND needs_review_at IS NULL
            )
            OR
            (
                technical_status = 'NEEDS_REVIEW'
                AND consecutive_failure_count >= 4
                AND technical_retry_at IS NULL
                AND needs_review_at IS NOT NULL
            )
        ),
    CONSTRAINT chk_bn_base_amount_target_state_failure_info
        CHECK (
            consecutive_failure_count = 0
            OR
            (
                last_failure_at IS NOT NULL
                AND last_failure_code IS NOT NULL
                AND btrim(last_failure_code) <> ''
                AND last_failure_message IS NOT NULL
                AND btrim(last_failure_message) <> ''
                AND last_failure_request_key IS NOT NULL
                AND btrim(last_failure_request_key) <> ''
            )
        )
);

CREATE INDEX idx_bn_base_amount_target_state_retry
    ON bid_notice_base_amount_collection_target_states(
        technical_status,
        technical_retry_at,
        bid_notice_id,
        target_type
    );

-- request_key는 같은 수집 시도의 실패가 대상 상태를 두 번 증가시키지 않게 하는 최종 방어선이다.
CREATE TABLE bid_notice_base_amount_collection_failure_events (
    id BIGSERIAL PRIMARY KEY,
    request_key VARCHAR(250) NOT NULL,
    collection_run_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    target_type VARCHAR(30) NOT NULL,
    failure_source VARCHAR(30) NOT NULL,
    processing_job_id BIGINT,
    error_code VARCHAR(100) NOT NULL,
    error_message VARCHAR(1000) NOT NULL,
    failed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_base_amount_failure_event_request_key
        UNIQUE (request_key),
    CONSTRAINT fk_bn_base_amount_failure_event_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_base_amount_failure_event_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_base_amount_failure_event_job
        FOREIGN KEY (processing_job_id)
        REFERENCES nara_source_payload_processing_jobs(id),
    CONSTRAINT chk_bn_base_amount_failure_event_request_key
        CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_base_amount_failure_event_target_type
        CHECK (target_type IN ('BASE_AMOUNT', 'A_VALUE')),
    CONSTRAINT chk_bn_base_amount_failure_event_source
        CHECK (failure_source IN ('NARA_CALL', 'SOURCE_PAYLOAD_JOB')),
    CONSTRAINT chk_bn_base_amount_failure_event_job_source
        CHECK (
            (failure_source = 'NARA_CALL' AND processing_job_id IS NULL)
            OR
            (failure_source = 'SOURCE_PAYLOAD_JOB' AND processing_job_id IS NOT NULL)
        ),
    CONSTRAINT chk_bn_base_amount_failure_event_error
        CHECK (
            btrim(error_code) <> ''
            AND btrim(error_message) <> ''
        )
);

CREATE INDEX idx_bn_base_amount_failure_event_target
    ON bid_notice_base_amount_collection_failure_events(
        bid_notice_id,
        target_type,
        failed_at DESC,
        id DESC
    );
