-- 공고 목록 Job의 업무 유형을 source operation에서 파생해 실행 범위로 저장한다.
ALTER TABLE nara_source_payload_processing_jobs
    ADD COLUMN business_type VARCHAR(20);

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

-- 알려진 source operation만 업무 유형으로 변환하며, 알 수 없는 값은 추측하지 않는다.
DO $$
DECLARE
    invalid_operation_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_operation_count
    FROM nara_source_payload_processing_jobs job
    JOIN bid_notice_source_payloads payload
      ON payload.processing_job_id = job.id
    WHERE job.payload_type = 'BID_NOTICE_LIST'
      AND payload.operation NOT IN (
          'GET_BID_PBLANC_LIST_INFO_CNSTWK',
          'GET_BID_PBLANC_LIST_INFO_THNG',
          'GET_BID_PBLANC_LIST_INFO_SERVC'
      );

    IF invalid_operation_count > 0 THEN
        RAISE EXCEPTION
            '기존 공고 목록 원문의 operation을 업무 유형으로 변환할 수 없습니다. invalid_operation_count=%',
            invalid_operation_count;
    END IF;
END
$$;

UPDATE nara_source_payload_processing_jobs job
SET business_type =
    CASE payload.operation
        WHEN 'GET_BID_PBLANC_LIST_INFO_CNSTWK' THEN 'CONSTRUCTION'
        WHEN 'GET_BID_PBLANC_LIST_INFO_THNG' THEN 'GOODS'
        WHEN 'GET_BID_PBLANC_LIST_INFO_SERVC' THEN 'SERVICE'
    END
FROM bid_notice_source_payloads payload
WHERE job.payload_type = 'BID_NOTICE_LIST'
  AND payload.processing_job_id = job.id;

ALTER TABLE nara_source_payload_processing_jobs
    ADD CONSTRAINT chk_nara_source_payload_jobs_business_type
        CHECK (
            (
                payload_type = 'BID_NOTICE_LIST'
                AND business_type IS NOT NULL
                AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
            )
            OR
            (
                payload_type <> 'BID_NOTICE_LIST'
                AND business_type IS NULL
            )
        );

DROP INDEX uq_nara_source_payload_jobs_bid_notice_page;

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_bid_notice_page
    ON nara_source_payload_processing_jobs(
        collection_run_id,
        collection_operation,
        business_type,
        query_type,
        page_no
    )
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type = 'BID_NOTICE_LIST';
