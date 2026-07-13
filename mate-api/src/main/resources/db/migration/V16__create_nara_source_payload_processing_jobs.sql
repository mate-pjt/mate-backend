-- 나라장터 원문 JSON의 처리권, 재시도, 완료 상태를 도메인 원문 테이블과 분리해 관리하는 공통 실행 장부다.
CREATE TABLE nara_source_payload_processing_jobs (
    id BIGSERIAL PRIMARY KEY,
    payload_type VARCHAR(50) NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    collection_run_id BIGINT,
    collection_operation VARCHAR(50),
    page_no INTEGER,
    status VARCHAR(30) NOT NULL,
    processing_token UUID,
    processing_started_at TIMESTAMPTZ,
    processing_attempt_count INTEGER NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMPTZ,
    item_count INTEGER NOT NULL DEFAULT 0,
    succeeded_item_count INTEGER NOT NULL DEFAULT 0,
    failed_item_count INTEGER NOT NULL DEFAULT 0,
    excluded_item_count INTEGER NOT NULL DEFAULT 0,
    processed_at TIMESTAMPTZ,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_nara_source_payload_jobs_request_key UNIQUE (request_key),
    CONSTRAINT fk_nara_source_payload_jobs_collection_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT chk_nara_source_payload_jobs_payload_type
        CHECK (payload_type IN ('PARTICIPATION_REGION')),
    CONSTRAINT chk_nara_source_payload_jobs_request_key_not_blank
        CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_nara_source_payload_jobs_collection_context
        CHECK ((collection_run_id IS NULL) = (collection_operation IS NULL)),
    CONSTRAINT chk_nara_source_payload_jobs_collection_operation
        CHECK (
            collection_operation IS NULL
            OR collection_operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')
        ),
    CONSTRAINT chk_nara_source_payload_jobs_page_no_positive
        CHECK (page_no IS NULL OR page_no > 0),
    CONSTRAINT chk_nara_source_payload_jobs_status
        CHECK (status IN ('RECEIVED', 'PROCESSING', 'RETRY_WAIT', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    CONSTRAINT chk_nara_source_payload_jobs_attempt_non_negative
        CHECK (processing_attempt_count >= 0),
    CONSTRAINT chk_nara_source_payload_jobs_item_count_non_negative
        CHECK (item_count >= 0),
    CONSTRAINT chk_nara_source_payload_jobs_succeeded_count_non_negative
        CHECK (succeeded_item_count >= 0),
    CONSTRAINT chk_nara_source_payload_jobs_failed_count_non_negative
        CHECK (failed_item_count >= 0),
    CONSTRAINT chk_nara_source_payload_jobs_excluded_count_non_negative
        CHECK (excluded_item_count >= 0),
    -- PROCESSING 작업만 token과 처리 시작 시각을 소유한다. 이전 worker는 새 token으로 바뀐 작업을 완료할 수 없다.
    CONSTRAINT chk_nara_source_payload_jobs_processing_owner
        CHECK (
            (status = 'PROCESSING' AND processing_token IS NOT NULL AND processing_started_at IS NOT NULL)
            OR
            (status <> 'PROCESSING' AND processing_token IS NULL AND processing_started_at IS NULL)
        ),
    CONSTRAINT chk_nara_source_payload_jobs_retry_time
        CHECK (
            (status = 'RETRY_WAIT' AND next_retry_at IS NOT NULL)
            OR
            (status <> 'RETRY_WAIT' AND next_retry_at IS NULL)
        ),
    -- 완료된 item은 정상 반영, 데이터 오류, 현재 실행 범위 제외 중 하나로 모두 설명되어야 한다.
    CONSTRAINT chk_nara_source_payload_jobs_terminal_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR item_count = succeeded_item_count + failed_item_count + excluded_item_count
        ),
    CONSTRAINT chk_nara_source_payload_jobs_processed_counts
        CHECK (status <> 'PROCESSED' OR failed_item_count = 0),
    CONSTRAINT chk_nara_source_payload_jobs_partial_counts
        CHECK (
            status <> 'PARTIALLY_PROCESSED'
            OR (succeeded_item_count > 0 AND failed_item_count > 0)
        ),
    CONSTRAINT chk_nara_source_payload_jobs_failed_counts
        CHECK (status <> 'FAILED' OR succeeded_item_count = 0)
);

-- 복구 작업은 상태별로 필요한 시각 컬럼만 읽도록 작은 partial index를 사용한다.
CREATE INDEX idx_nara_source_payload_jobs_received
    ON nara_source_payload_processing_jobs(created_at, id)
    WHERE status = 'RECEIVED' AND deleted_at IS NULL;

CREATE INDEX idx_nara_source_payload_jobs_retry_wait
    ON nara_source_payload_processing_jobs(next_retry_at, id)
    WHERE status = 'RETRY_WAIT' AND deleted_at IS NULL;

CREATE INDEX idx_nara_source_payload_jobs_processing
    ON nara_source_payload_processing_jobs(processing_started_at, id)
    WHERE status = 'PROCESSING' AND deleted_at IS NULL;

CREATE INDEX idx_nara_source_payload_jobs_run_operation_status
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, status)
    WHERE collection_run_id IS NOT NULL AND deleted_at IS NULL;

-- 같은 수집 실행의 같은 작업 페이지를 다른 request key로 중복 저장하지 못하게 한다.
CREATE UNIQUE INDEX uq_nara_source_payload_jobs_run_operation_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, page_no)
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL;

-- 참가가능지역 원문은 처리 실행 장부 한 건만 참조한다. 기존 실행 상태 컬럼은 애플리케이션 이관이 끝날 때까지 유지한다.
ALTER TABLE bid_notice_participation_region_source_payloads
    ADD COLUMN processing_job_id BIGINT,
    ADD CONSTRAINT fk_bn_participation_payload_processing_job
        FOREIGN KEY (processing_job_id)
        REFERENCES nara_source_payload_processing_jobs(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT uq_bn_participation_payload_processing_job UNIQUE (processing_job_id);

-- 기존 참가가능지역 원문의 실행 상태와 처리 건수를 공통 Job으로 옮긴다.
-- WINDOW 범위 밖 item은 기존 item_count와 성공/실패 합계의 차이로 복원한다.
INSERT INTO nara_source_payload_processing_jobs (
    payload_type,
    request_key,
    collection_run_id,
    collection_operation,
    page_no,
    status,
    processing_attempt_count,
    item_count,
    succeeded_item_count,
    failed_item_count,
    excluded_item_count,
    processed_at,
    error_message,
    created_at,
    updated_at,
    deleted_at
)
SELECT
    'PARTICIPATION_REGION',
    payload.request_key,
    payload.collection_run_id,
    payload.collection_operation,
    CASE
        WHEN payload.request_params ->> 'pageNo' ~ '^[1-9][0-9]{0,8}$'
            THEN (payload.request_params ->> 'pageNo')::INTEGER
        ELSE NULL
    END,
    payload.status,
    CASE WHEN payload.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED') THEN 1 ELSE 0 END,
    payload.item_count,
    payload.succeeded_item_count,
    payload.failed_item_count,
    CASE
        WHEN payload.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            THEN payload.item_count - payload.succeeded_item_count - payload.failed_item_count
        ELSE 0
    END,
    payload.processed_at,
    payload.error_message,
    payload.created_at,
    payload.updated_at,
    payload.deleted_at
FROM bid_notice_participation_region_source_payloads payload;

UPDATE bid_notice_participation_region_source_payloads payload
SET processing_job_id = job.id
FROM nara_source_payload_processing_jobs job
WHERE job.payload_type = 'PARTICIPATION_REGION'
  AND job.request_key = payload.request_key;

-- migration은 기존 원문이 하나라도 Job과 연결되지 않으면 성공한 것으로 처리하지 않는다.
DO $$
DECLARE
    payload_count BIGINT;
    linked_payload_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO payload_count
    FROM bid_notice_participation_region_source_payloads;

    SELECT COUNT(*)
    INTO linked_payload_count
    FROM bid_notice_participation_region_source_payloads payload
    JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
     AND job.payload_type = 'PARTICIPATION_REGION';

    IF payload_count <> linked_payload_count THEN
        RAISE EXCEPTION
            '참가가능지역 원문 Job 이관 건수가 일치하지 않습니다. payload_count=%, linked_payload_count=%',
            payload_count,
            linked_payload_count;
    END IF;
END
$$;

-- 기존 데이터의 1:1 연결을 검증한 뒤 신규 원문도 반드시 공통 Job을 참조하도록 강제한다.
ALTER TABLE bid_notice_participation_region_source_payloads
    ALTER COLUMN processing_job_id SET NOT NULL,
    ADD CONSTRAINT chk_bn_participation_window_page_no
        CHECK (
            request_scope <> 'WINDOW'
            OR COALESCE(request_params ->> 'pageNo' ~ '^[1-9][0-9]{0,8}$', FALSE)
        );

-- 실행 상태의 단일 원천은 공통 Job이다. 원문 테이블에는 나라장터 응답 자체를 설명하는 값만 남긴다.
DROP INDEX idx_bn_participation_payloads_status;

ALTER TABLE bid_notice_participation_region_source_payloads
    DROP CONSTRAINT chk_bn_participation_payload_status,
    DROP CONSTRAINT chk_bn_participation_payload_succeeded_count_non_negative,
    DROP CONSTRAINT chk_bn_participation_payload_failed_count_non_negative,
    DROP CONSTRAINT chk_bn_participation_payload_processed_has_counts,
    DROP COLUMN processed_at,
    DROP COLUMN status,
    DROP COLUMN succeeded_item_count,
    DROP COLUMN failed_item_count,
    DROP COLUMN error_message;
