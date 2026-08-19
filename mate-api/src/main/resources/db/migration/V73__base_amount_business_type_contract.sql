-- MAT-114는 기초금액 원문, Job, 자동 target과 수동 요청이 같은 업무 유형을 보존하도록 확장한다.
ALTER TABLE bid_notice_base_amount_source_payloads
    ADD COLUMN business_type VARCHAR(20);

ALTER TABLE bid_notice_base_amount_collection_run_targets
    ADD COLUMN business_type VARCHAR(20);

ALTER TABLE bid_notice_base_amount_manual_collection_requests
    ADD COLUMN business_type VARCHAR(20);

-- MAT-114 이전의 기초금액과 A 원문은 공사 API만 지원했다.
UPDATE bid_notice_base_amount_source_payloads
SET business_type = 'CONSTRUCTION';

UPDATE nara_source_payload_processing_jobs job
SET business_type = 'CONSTRUCTION'
FROM bid_notice_base_amount_source_payloads payload
WHERE job.payload_type = 'BASE_AMOUNT'
  AND payload.processing_job_id = job.id;

-- 자동·수동 단건 요청은 연결된 공고가 소유한 불변 업무 유형으로 backfill한다.
UPDATE bid_notice_base_amount_collection_run_targets target
SET business_type = notice.bid_type
FROM bid_notices notice
WHERE notice.id = target.bid_notice_id;

UPDATE bid_notice_base_amount_manual_collection_requests request
SET business_type = notice.bid_type
FROM bid_notices notice
WHERE notice.id = request.bid_notice_id;

DO
$$
DECLARE
    invalid_payload_job_count BIGINT;
    invalid_payload_linked_job_count BIGINT;
    invalid_a_value_count BIGINT;
    invalid_target_count BIGINT;
    invalid_manual_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_payload_job_count
    FROM nara_source_payload_processing_jobs job
    LEFT JOIN bid_notice_base_amount_source_payloads payload
      ON payload.processing_job_id = job.id
    WHERE job.payload_type = 'BASE_AMOUNT'
      AND (
          payload.id IS NULL
          OR payload.business_type IS DISTINCT FROM 'CONSTRUCTION'
          OR job.business_type IS DISTINCT FROM 'CONSTRUCTION'
      );

    IF invalid_payload_job_count > 0 THEN
        RAISE EXCEPTION
            '기존 BASE_AMOUNT/A_VALUE Job과 원문을 공사 업무 유형으로 확정할 수 없습니다. count=%',
            invalid_payload_job_count;
    END IF;

    -- 모든 기초금액 원문도 역방향으로 올바른 BASE_AMOUNT Job과 같은 업무 유형에 연결돼야 한다.
    SELECT COUNT(*)
    INTO invalid_payload_linked_job_count
    FROM bid_notice_base_amount_source_payloads payload
    LEFT JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
    WHERE job.id IS NULL
       OR job.payload_type IS DISTINCT FROM 'BASE_AMOUNT'
       OR job.business_type IS DISTINCT FROM payload.business_type;

    IF invalid_payload_linked_job_count > 0 THEN
        RAISE EXCEPTION
            '기초금액 원문과 연결된 Job의 유형 또는 업무 유형이 올바르지 않습니다. count=%',
            invalid_payload_linked_job_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_a_value_count
    FROM bid_notice_base_amount_source_payloads payload
    LEFT JOIN bid_notices notice ON notice.id = payload.target_bid_notice_id
    WHERE payload.source_operation = 'A_VALUE'
      AND (
          payload.business_type IS DISTINCT FROM 'CONSTRUCTION'
          OR payload.request_scope <> 'BID_NOTICE'
          OR notice.id IS NULL
          OR notice.bid_type IS DISTINCT FROM 'CONSTRUCTION'
      );

    IF invalid_a_value_count > 0 THEN
        RAISE EXCEPTION
            '비공사 또는 공고 연결이 올바르지 않은 기존 A_VALUE 원문이 있습니다. count=%',
            invalid_a_value_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_target_count
    FROM bid_notice_base_amount_collection_run_targets target
    LEFT JOIN bid_notices notice ON notice.id = target.bid_notice_id
    WHERE notice.id IS NULL
       OR target.business_type IS NULL
       OR target.business_type IS DISTINCT FROM notice.bid_type
       OR (target.target_type = 'A_VALUE' AND target.business_type <> 'CONSTRUCTION');

    IF invalid_target_count > 0 THEN
        RAISE EXCEPTION
            '자동 재확인 target의 공고 업무 유형 또는 A_VALUE 계약이 올바르지 않습니다. count=%',
            invalid_target_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_manual_count
    FROM bid_notice_base_amount_manual_collection_requests request
    LEFT JOIN bid_notices notice ON notice.id = request.bid_notice_id
    WHERE notice.id IS NULL
       OR request.business_type IS NULL
       OR request.business_type IS DISTINCT FROM notice.bid_type
       OR (request.target_type = 'A_VALUE' AND request.business_type <> 'CONSTRUCTION');

    IF invalid_manual_count > 0 THEN
        RAISE EXCEPTION
            '수동 재수집 request의 공고 업무 유형 또는 A_VALUE 계약이 올바르지 않습니다. count=%',
            invalid_manual_count;
    END IF;
END
$$;

ALTER TABLE bid_notice_base_amount_source_payloads
    ALTER COLUMN business_type SET NOT NULL,
    ADD CONSTRAINT chk_bn_base_amount_payload_business_type
        CHECK (business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')),
    ADD CONSTRAINT chk_bn_base_amount_payload_operation_business
        CHECK (source_operation = 'BASE_AMOUNT' OR business_type = 'CONSTRUCTION');

ALTER TABLE bid_notice_base_amount_collection_run_targets
    ALTER COLUMN business_type SET NOT NULL,
    ADD CONSTRAINT chk_bn_base_amount_run_target_business_type
        CHECK (business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')),
    ADD CONSTRAINT chk_bn_base_amount_run_target_type_business
        CHECK (target_type = 'BASE_AMOUNT' OR business_type = 'CONSTRUCTION');

-- 단건 원문과 orchestration snapshot은 공고의 불변 업무 유형과 DB에서도 함께 묶인다.
ALTER TABLE bid_notices
    ADD CONSTRAINT uq_bid_notices_id_bid_type UNIQUE (id, bid_type);

ALTER TABLE bid_notice_base_amount_source_payloads
    ADD CONSTRAINT fk_bn_base_amount_payload_notice_business_type
        FOREIGN KEY (target_bid_notice_id, business_type)
        REFERENCES bid_notices(id, bid_type)
        ON DELETE RESTRICT;

ALTER TABLE bid_notice_base_amount_collection_run_targets
    ADD CONSTRAINT fk_bn_base_amount_run_target_notice_business_type
        FOREIGN KEY (bid_notice_id, business_type)
        REFERENCES bid_notices(id, bid_type)
        ON DELETE RESTRICT;

ALTER TABLE bid_notice_base_amount_manual_collection_requests
    ADD CONSTRAINT fk_bn_base_amount_manual_notice_business_type
        FOREIGN KEY (bid_notice_id, business_type)
        REFERENCES bid_notices(id, bid_type)
        ON DELETE RESTRICT;

ALTER TABLE bid_notice_base_amount_manual_collection_requests
    ALTER COLUMN business_type SET NOT NULL,
    ADD CONSTRAINT chk_bn_base_amount_manual_business_type
        CHECK (business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')),
    ADD CONSTRAINT chk_bn_base_amount_manual_target_business
        CHECK (target_type = 'BASE_AMOUNT' OR business_type = 'CONSTRUCTION');

-- 공통 Job은 BASE_AMOUNT payload type에서 업무 유형을 필수로 저장한다.
ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_business_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_business_type
        CHECK (
            (
                payload_type = 'BID_NOTICE_LIST'
                AND business_type IS NOT NULL
                AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
            )
            OR (
                payload_type = 'PURCHASE_ITEM'
                AND business_type IS NOT NULL
                AND business_type IN ('GOODS', 'SERVICE')
            )
            OR (
                payload_type = 'BASE_AMOUNT'
                AND business_type IS NOT NULL
                AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
            )
            OR (
                payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM', 'BASE_AMOUNT')
                AND business_type IS NULL
            )
        );

-- 원문과 Job의 업무 유형을 DB에서도 함께 묶어 A_VALUE 공사 제한을 우회하지 못하게 한다.
ALTER TABLE nara_source_payload_processing_jobs
    ADD CONSTRAINT uq_nara_source_payload_job_id_business_type UNIQUE (id, business_type);

ALTER TABLE bid_notice_base_amount_source_payloads
    ADD CONSTRAINT fk_bn_base_amount_payload_job_business_type
        FOREIGN KEY (processing_job_id, business_type)
        REFERENCES nara_source_payload_processing_jobs(id, business_type)
        ON DELETE RESTRICT;

-- BASE_AMOUNT WINDOW 페이지는 같은 Run 안에서도 업무 유형별로 독립적인 identity다.
DROP INDEX uq_nara_source_payload_jobs_other_page;

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_other_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, page_no)
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM', 'BID_RESULT', 'BASE_AMOUNT');

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_base_amount_window_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, business_type, page_no)
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type = 'BASE_AMOUNT';

-- 기존 물품·용역 미확인 backlog와 이후 신규 공고를 자동 재확인 대상으로 활성화한다.
UPDATE bid_notice_base_amount_collection_states state
SET next_check_at = state.created_at,
    updated_at = CURRENT_TIMESTAMP
FROM bid_notices notice
WHERE notice.id = state.bid_notice_id
  AND notice.bid_type IN ('GOODS', 'SERVICE')
  AND notice.deleted_at IS NULL
  AND state.publication_status = 'UNCHECKED'
  AND state.next_check_at IS NULL
  AND state.last_complete_snapshot_at IS NULL;
