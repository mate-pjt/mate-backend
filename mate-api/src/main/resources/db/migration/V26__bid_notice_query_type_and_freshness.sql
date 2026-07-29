-- 공고 목록 수집 Job의 공식 조회 기준과 공고 원본 버전을 저장한다.
ALTER TABLE nara_source_payload_processing_jobs
    ADD COLUMN query_type VARCHAR(30);

ALTER TABLE bid_notices
    ADD COLUMN source_version_at TIMESTAMPTZ;

-- 기존 공고 목록 Job은 반드시 한 건의 공고 목록 원문과 연결되어 있어야 한다.
DO $$
DECLARE
    invalid_job_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_job_count
    FROM nara_source_payload_processing_jobs job
    WHERE job.payload_type = 'BID_NOTICE_LIST'
      AND (
          SELECT COUNT(*)
          FROM bid_notice_source_payloads payload
          WHERE payload.processing_job_id = job.id
      ) <> 1;

    IF invalid_job_count > 0 THEN
        RAISE EXCEPTION
            '공고 목록 Job과 원문의 1:1 연결 계약을 만족하지 않는 Job이 있습니다. invalid_job_count=%',
            invalid_job_count;
    END IF;
END
$$;

-- 문자열과 정수 1, 2, 3만 공식 조회 기준으로 인정한다.
DO $$
DECLARE
    invalid_payload_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_payload_count
    FROM nara_source_payload_processing_jobs job
    JOIN bid_notice_source_payloads payload
      ON payload.processing_job_id = job.id
    WHERE job.payload_type = 'BID_NOTICE_LIST'
      AND (
          jsonb_typeof(payload.request_params -> 'inqryDiv') IS NULL
          OR jsonb_typeof(payload.request_params -> 'inqryDiv') NOT IN ('string', 'number')
          OR payload.request_params ->> 'inqryDiv' NOT IN ('1', '2', '3')
      );

    IF invalid_payload_count > 0 THEN
        RAISE EXCEPTION
            '기존 공고 목록 원문의 inqryDiv를 공식 조회 기준으로 변환할 수 없습니다. invalid_payload_count=%',
            invalid_payload_count;
    END IF;
END
$$;

UPDATE nara_source_payload_processing_jobs job
SET query_type =
    CASE payload.request_params ->> 'inqryDiv'
        WHEN '1' THEN 'REGISTERED_AT'
        WHEN '2' THEN 'BID_NOTICE_NO'
        WHEN '3' THEN 'CHANGED_AT'
    END
FROM bid_notice_source_payloads payload
WHERE job.payload_type = 'BID_NOTICE_LIST'
  AND payload.processing_job_id = job.id;

ALTER TABLE nara_source_payload_processing_jobs
    ADD CONSTRAINT chk_nara_source_payload_jobs_query_type
        CHECK (
            (
                payload_type = 'BID_NOTICE_LIST'
                AND query_type IS NOT NULL
                AND query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO', 'CHANGED_AT')
            )
            OR
            (
                payload_type <> 'BID_NOTICE_LIST'
                AND query_type IS NULL
            )
        );

DROP INDEX uq_nara_source_payload_jobs_run_operation_page;

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_bid_notice_page
    ON nara_source_payload_processing_jobs(
        collection_run_id,
        collection_operation,
        query_type,
        page_no
    )
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type = 'BID_NOTICE_LIST';

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_other_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, page_no)
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type <> 'BID_NOTICE_LIST';
