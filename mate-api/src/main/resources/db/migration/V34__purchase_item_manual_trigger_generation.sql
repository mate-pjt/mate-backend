-- MAT-61 generation별 Airflow 제출 소유권과 영구/일시 실패 상태를 보존한다.
ALTER TABLE bid_notice_purchase_item_manual_collection_requests
    ADD COLUMN trigger_generation BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN trigger_attempt_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN trigger_status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN trigger_submission_token UUID,
    ADD COLUMN trigger_submission_started_at TIMESTAMPTZ,
    ADD COLUMN next_retry_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_bn_purchase_manual_trigger_generation CHECK (trigger_generation > 0),
    ADD CONSTRAINT chk_bn_purchase_manual_trigger_attempt CHECK (trigger_attempt_count >= 0),
    ADD CONSTRAINT chk_bn_purchase_manual_trigger_status
        CHECK (trigger_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED', 'PERMANENT_FAILED')),
    ADD CONSTRAINT chk_bn_purchase_manual_trigger_state CHECK (
        (
            trigger_status = 'PENDING'
            AND trigger_submission_token IS NULL
            AND trigger_submission_started_at IS NULL
        )
        OR (
            trigger_status = 'SUBMITTING'
            AND trigger_attempt_count > 0
            AND trigger_submission_token IS NOT NULL
            AND trigger_submission_started_at IS NOT NULL
            AND next_retry_at IS NULL
        )
        OR (
            trigger_status IN ('SUBMITTED', 'PERMANENT_FAILED')
            AND trigger_attempt_count > 0
            AND trigger_submission_token IS NULL
            AND trigger_submission_started_at IS NULL
            AND next_retry_at IS NULL
        )
    ),
    ADD CONSTRAINT chk_bn_purchase_manual_trigger_lifecycle CHECK (
        (status = 'PENDING' AND trigger_status IN ('PENDING', 'SUBMITTING', 'SUBMITTED'))
        OR (status IN ('PROCESSING', 'SUCCEEDED', 'NO_DATA') AND trigger_status = 'SUBMITTED')
        OR (status = 'FAILED' AND trigger_status IN ('SUBMITTED', 'PERMANENT_FAILED'))
    );

ALTER TABLE bid_notice_purchase_item_manual_collection_requests
    DROP CONSTRAINT chk_bn_purchase_manual_lifecycle,
    ADD CONSTRAINT chk_bn_purchase_manual_lifecycle CHECK (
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
            AND completed_at IS NOT NULL
            AND last_error_code IS NOT NULL
            AND btrim(last_error_code) <> ''
            AND last_error_message IS NOT NULL
            AND btrim(last_error_message) <> ''
            AND (
                (processing_token IS NOT NULL AND processing_started_at IS NOT NULL)
                OR (trigger_status = 'PERMANENT_FAILED' AND processing_token IS NULL AND processing_started_at IS NULL)
            )
        )
    );

CREATE INDEX idx_bn_purchase_manual_trigger_recovery
    ON bid_notice_purchase_item_manual_collection_requests(trigger_status, next_retry_at, trigger_submission_started_at, id)
    WHERE status = 'PENDING';
