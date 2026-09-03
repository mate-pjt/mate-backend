-- 공고는 저장 직후 공개하지 않는다. 사용자 공개 전에 확인해야 하는 수집 항목을 공고별로 기록한다.
-- 수집 결과 전체를 복사하지 않고, 실제로 처음 시도했다는 것을 다시 찾을 수 있는 위치와 결과만 저장한다.
CREATE TABLE bid_notice_user_publication_requirements (
    bid_notice_id BIGINT NOT NULL,
    requirement_type VARCHAR(40) NOT NULL,
    first_attempted_at TIMESTAMPTZ,
    first_outcome VARCHAR(30),
    evidence_kind VARCHAR(40),
    evidence_collection_run_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_bn_user_publication_requirement
        PRIMARY KEY (bid_notice_id, requirement_type),
    CONSTRAINT fk_bn_user_publication_requirement_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_user_publication_requirement_run
        FOREIGN KEY (evidence_collection_run_id) REFERENCES nara_collection_runs(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bn_user_publication_requirement_type
        CHECK (requirement_type IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION', 'PURCHASE_ITEM', 'BASE_AMOUNT')),
    CONSTRAINT chk_bn_user_publication_requirement_outcome
        CHECK (first_outcome IS NULL OR first_outcome IN ('HAS_ROWS', 'NO_ROWS', 'FAILED', 'UNKNOWN')),
    CONSTRAINT chk_bn_user_publication_requirement_evidence_kind
        CHECK (
            evidence_kind IS NULL
            OR evidence_kind IN (
                'ENRICHMENT_STATUS',
                'PURCHASE_ITEM_TARGET',
                'BASE_AMOUNT_TARGET',
                'SOURCE_PAYLOAD_JOB'
            )
        ),
    -- 처음 시도한 시각, 결과, 근거 종류, 수집 실행 ID는 모두 함께 기록되거나 모두 비어 있어야 한다.
    CONSTRAINT chk_bn_user_publication_requirement_first_evidence
        CHECK (
            (first_attempted_at IS NULL AND first_outcome IS NULL AND evidence_kind IS NULL AND evidence_collection_run_id IS NULL)
            OR
            (first_attempted_at IS NOT NULL AND first_outcome IS NOT NULL AND evidence_kind IS NOT NULL AND evidence_collection_run_id IS NOT NULL)
        )
);

CREATE INDEX idx_bn_user_publication_requirement_run
    ON bid_notice_user_publication_requirements(evidence_collection_run_id)
    WHERE evidence_collection_run_id IS NOT NULL;

-- 공고가 사용자에게 처음 공개된 시각은 한 번만 저장하며 이후 재수집으로 바꾸지 않는다.
-- 공고마다 한 행만 저장해 중복 공개 기록을 막고 공개 여부도 빠르게 확인한다.
CREATE TABLE bid_notice_user_publications (
    bid_notice_id BIGINT PRIMARY KEY,
    published_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_bn_user_publication_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT
);

-- 모든 공고는 업종 제한, 참가 가능 지역, 기초금액 수집을 한 번씩 시도해야 한다.
INSERT INTO bid_notice_user_publication_requirements (bid_notice_id, requirement_type)
SELECT notice.id, requirement.requirement_type
FROM bid_notices notice
CROSS JOIN (
    VALUES ('LICENSE_LIMIT'), ('PARTICIPATION_REGION'), ('BASE_AMOUNT')
) requirement(requirement_type)
ON CONFLICT (bid_notice_id, requirement_type) DO NOTHING;

-- 구매품목은 나라장터 API가 제공되는 물품·용역 공고에만 요구한다.
INSERT INTO bid_notice_user_publication_requirements (bid_notice_id, requirement_type)
SELECT notice.id, 'PURCHASE_ITEM'
FROM bid_notices notice
WHERE notice.bid_type IN ('GOODS', 'SERVICE')
ON CONFLICT (bid_notice_id, requirement_type) DO NOTHING;

CREATE TEMP TABLE v102_user_publication_evidence_candidates (
    bid_notice_id BIGINT NOT NULL,
    requirement_type VARCHAR(40) NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL,
    outcome VARCHAR(30) NOT NULL,
    evidence_kind VARCHAR(40) NOT NULL,
    collection_run_id BIGINT NOT NULL,
    evidence_order BIGINT NOT NULL
) ON COMMIT DROP;

-- 업종·지역 수집 상태에는 공고마다 현재 결과만 남으므로 과거 결과를 추측하지 않는다.
-- 현재 결과가 같은 수집 실행의 공고와 종료된 작업에 연결될 때만 실제 시도로 인정한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    status.bid_notice_id,
    status.enrichment_type,
    status.processed_at,
    CASE status.status WHEN 'FETCH_FAILED' THEN 'FAILED' ELSE status.status END,
    'ENRICHMENT_STATUS',
    status.collection_run_id,
    status.id
FROM bid_notice_enrichment_statuses status
JOIN nara_collection_runs collection_run
  ON collection_run.id = status.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN nara_collection_run_notices run_notice
  ON run_notice.collection_run_id = status.collection_run_id
 AND run_notice.bid_notice_id = status.bid_notice_id
 AND run_notice.deleted_at IS NULL
JOIN nara_collection_run_operations operation
  ON operation.collection_run_id = status.collection_run_id
 AND operation.operation = status.enrichment_type
 AND operation.status IN ('COMPLETED', 'PARTIALLY_FAILED', 'FAILED')
 AND operation.completed_at IS NOT NULL
 AND operation.deleted_at IS NULL
WHERE status.enrichment_type IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION')
  AND status.status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED', 'UNKNOWN')
  AND status.collection_run_id IS NOT NULL
  AND status.processed_at IS NOT NULL
  AND status.deleted_at IS NULL;

-- 외부 요청 실패가 해당 공고의 수집 요청에 직접 연결될 때만 그 공고의 실패 시도로 인정한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    target.bid_notice_id,
    'PURCHASE_ITEM',
    failure.failed_at,
    'FAILED',
    'PURCHASE_ITEM_TARGET',
    target.collection_run_id,
    target.id
FROM bid_notice_purchase_item_collection_targets target
JOIN nara_collection_runs collection_run
  ON collection_run.id = target.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN bid_notice_purchase_item_collection_failure_events failure
  ON failure.id = target.external_failure_event_id
 AND failure.target_id = target.id
 AND failure.direct_request_key = target.direct_request_key
JOIN bid_notices notice
  ON notice.id = target.bid_notice_id
 AND notice.deleted_at IS NULL
 AND notice.bid_type = target.business_type
WHERE target.outcome = 'EXTERNAL_FAILED'
  AND target.resolved_at IS NOT NULL;

-- 구매품목 원문을 받았더라도 예상한 모든 원문 처리가 끝나고 현재 결과에 반영됐을 때만 성공으로 인정한다.
WITH target_jobs AS (
    SELECT
        target.id AS target_id,
        COUNT(*) AS payload_count,
        COUNT(*) FILTER (
            WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
              AND job.processed_at IS NOT NULL
              AND job.deleted_at IS NULL
              AND job.payload_type = 'PURCHASE_ITEM'
              AND job.collection_run_id = target.collection_run_id
              AND job.collection_operation = 'PURCHASE_ITEM'
              AND job.business_type = target.business_type
              AND payload.deleted_at IS NULL
              AND payload.collection_run_id = target.collection_run_id
              AND payload.collection_operation = 'PURCHASE_ITEM'
              AND payload.business_type = target.business_type
              AND payload.collection_target_id = target.id
        ) AS terminal_payload_count,
        MAX(job.processed_at) AS last_job_processed_at
    FROM bid_notice_purchase_item_collection_targets target
    JOIN bid_notice_purchase_item_target_payloads target_payload
      ON target_payload.target_id = target.id
    JOIN bid_notice_purchase_item_source_payloads payload
      ON payload.id = target_payload.source_payload_id
    JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
    GROUP BY target.id
)
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    target.bid_notice_id,
    'PURCHASE_ITEM',
    GREATEST(target.resolved_at, section.last_attempted_at, target_jobs.last_job_processed_at),
    CASE section.status WHEN 'FETCH_FAILED' THEN 'FAILED' ELSE section.status END,
    'PURCHASE_ITEM_TARGET',
    target.collection_run_id,
    target.id
FROM bid_notice_purchase_item_collection_targets target
JOIN nara_collection_runs collection_run
  ON collection_run.id = target.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN target_jobs
  ON target_jobs.target_id = target.id
JOIN bid_notice_purchase_item_section_states section
  ON section.bid_notice_id = target.bid_notice_id
 AND section.applied_target_id = target.id
 AND section.collection_run_id = target.collection_run_id
JOIN bid_notices notice
  ON notice.id = target.bid_notice_id
 AND notice.deleted_at IS NULL
 AND notice.bid_type = target.business_type
WHERE target.outcome = 'SOURCE_RECEIVED'
  AND target.resolved_at IS NOT NULL
  AND target.apply_result = 'APPLIED'
  AND section.status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED')
  AND section.last_attempted_at IS NOT NULL
  AND target.expected_direct_payload_count IS NOT NULL
  AND target_jobs.payload_count = target.expected_direct_payload_count
  AND target_jobs.terminal_payload_count = target_jobs.payload_count;

-- 구매품목 결과 반영이 실패해 이전 결과를 유지한 경우, 그 실패 표시가 저장돼 있을 때만 실패 시도로 인정한다.
WITH target_jobs AS (
    SELECT
        target.id AS target_id,
        COUNT(*) AS payload_count,
        COUNT(*) FILTER (
            WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
              AND job.processed_at IS NOT NULL
              AND job.deleted_at IS NULL
              AND job.payload_type = 'PURCHASE_ITEM'
              AND job.collection_run_id = target.collection_run_id
              AND job.collection_operation = 'PURCHASE_ITEM'
              AND job.business_type = target.business_type
              AND payload.deleted_at IS NULL
              AND payload.collection_run_id = target.collection_run_id
              AND payload.collection_operation = 'PURCHASE_ITEM'
              AND payload.business_type = target.business_type
              AND payload.collection_target_id = target.id
        ) AS terminal_payload_count,
        MAX(job.processed_at) AS last_job_processed_at
    FROM bid_notice_purchase_item_collection_targets target
    JOIN bid_notice_purchase_item_target_payloads target_payload
      ON target_payload.target_id = target.id
    JOIN bid_notice_purchase_item_source_payloads payload
      ON payload.id = target_payload.source_payload_id
    JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
    GROUP BY target.id
)
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    target.bid_notice_id,
    'PURCHASE_ITEM',
    GREATEST(target.resolved_at, target.updated_at, target_jobs.last_job_processed_at),
    'FAILED',
    'PURCHASE_ITEM_TARGET',
    target.collection_run_id,
    target.id
FROM bid_notice_purchase_item_collection_targets target
JOIN nara_collection_runs collection_run
  ON collection_run.id = target.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN target_jobs
  ON target_jobs.target_id = target.id
JOIN bid_notices notice
  ON notice.id = target.bid_notice_id
 AND notice.deleted_at IS NULL
 AND notice.bid_type = target.business_type
WHERE target.outcome = 'SOURCE_RECEIVED'
  AND target.resolved_at IS NOT NULL
  AND target.apply_result = 'FAILED_RETAINED'
  AND target.expected_direct_payload_count IS NOT NULL
  AND target_jobs.payload_count = target.expected_direct_payload_count
  AND target_jobs.terminal_payload_count = target_jobs.payload_count;

-- 자동 기초금액 단건 수집은 공고별 요청, 받은 원문, 처리 완료 기록이 모두 같은 수집 실행과 업무 유형을 가리켜야 한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    target.bid_notice_id,
    'BASE_AMOUNT',
    job.processed_at,
    CASE
        WHEN job.status = 'FAILED' THEN 'FAILED'
        WHEN EXISTS (
            SELECT 1
            FROM bid_notice_base_amounts value
            WHERE value.bid_notice_id = target.bid_notice_id
              AND value.source_payload_id = payload.id
              AND value.deleted_at IS NULL
        ) THEN 'HAS_ROWS'
        WHEN job.status = 'PROCESSED' AND job.item_count = 0 THEN 'NO_ROWS'
        ELSE 'UNKNOWN'
    END,
    'BASE_AMOUNT_TARGET',
    target.collection_run_id,
    target.id
FROM bid_notice_base_amount_collection_run_targets target
JOIN nara_collection_runs collection_run
  ON collection_run.id = target.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN bid_notice_base_amount_source_payloads payload
  ON payload.id = target.source_payload_id
 AND payload.collection_run_id = target.collection_run_id
 AND payload.target_bid_notice_id = target.bid_notice_id
 AND payload.business_type = target.business_type
 AND payload.collection_operation = 'BASE_AMOUNT'
 AND payload.source_operation = 'BASE_AMOUNT'
 AND payload.request_scope = 'BID_NOTICE'
 AND payload.deleted_at IS NULL
JOIN nara_source_payload_processing_jobs job
  ON job.id = payload.processing_job_id
 AND job.collection_run_id = target.collection_run_id
 AND job.collection_operation = 'BASE_AMOUNT'
 AND job.payload_type = 'BASE_AMOUNT'
 AND job.business_type = target.business_type
 AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
 AND job.processed_at IS NOT NULL
 AND job.deleted_at IS NULL
WHERE target.target_type = 'BASE_AMOUNT'
  AND target.source_payload_id IS NOT NULL
  AND target.external_failure_event_id IS NULL;

-- 자동 기초금액 외부 요청 실패는 공고별 요청과 실패 기록이 같은 요청인지 확인하고, 처리 완료 기록이 있으면 함께 확인한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    target.bid_notice_id,
    'BASE_AMOUNT',
    failure.failed_at,
    'FAILED',
    'BASE_AMOUNT_TARGET',
    target.collection_run_id,
    target.id
FROM bid_notice_base_amount_collection_run_targets target
JOIN nara_collection_runs collection_run
  ON collection_run.id = target.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN bid_notice_base_amount_collection_failure_events failure
  ON failure.id = target.external_failure_event_id
 AND failure.collection_run_id = target.collection_run_id
 AND failure.bid_notice_id = target.bid_notice_id
 AND failure.target_type = target.target_type
 AND failure.request_key = target.request_key
LEFT JOIN nara_source_payload_processing_jobs failure_job
  ON failure_job.id = failure.processing_job_id
WHERE target.target_type = 'BASE_AMOUNT'
  AND target.source_payload_id IS NULL
  AND target.external_failure_event_id IS NOT NULL
  AND (
      (failure.failure_source = 'NARA_CALL' AND failure.processing_job_id IS NULL)
      OR (
          failure.failure_source = 'SOURCE_PAYLOAD_JOB'
          AND failure_job.payload_type = 'BASE_AMOUNT'
          AND failure_job.collection_run_id = target.collection_run_id
          AND failure_job.collection_operation = 'BASE_AMOUNT'
          AND failure_job.business_type = target.business_type
          AND failure_job.status = 'FAILED'
          AND failure_job.processed_at IS NOT NULL
          AND failure_job.deleted_at IS NULL
      )
  );

-- 수동 기초금액 단건 수집의 성공·0건 결과는 요청, 받은 원문, 처리 완료 기록을 모두 확인한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    request.bid_notice_id,
    'BASE_AMOUNT',
    GREATEST(request.completed_at, job.processed_at),
    CASE request.status WHEN 'SUCCEEDED' THEN 'HAS_ROWS' ELSE 'NO_ROWS' END,
    'BASE_AMOUNT_TARGET',
    request.collection_run_id,
    request.id
FROM bid_notice_base_amount_manual_collection_requests request
JOIN nara_collection_runs collection_run
  ON collection_run.id = request.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN nara_source_payload_processing_jobs job
  ON job.id = request.processing_job_id
 AND job.collection_run_id = request.collection_run_id
 AND job.collection_operation = 'BASE_AMOUNT'
 AND job.payload_type = 'BASE_AMOUNT'
 AND job.business_type = request.business_type
 AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
 AND job.processed_at IS NOT NULL
 AND job.deleted_at IS NULL
JOIN bid_notice_base_amount_source_payloads payload
  ON payload.processing_job_id = job.id
 AND payload.manual_collection_request_id = request.id
 AND payload.collection_run_id = request.collection_run_id
 AND payload.target_bid_notice_id = request.bid_notice_id
 AND payload.business_type = request.business_type
 AND payload.collection_operation = 'BASE_AMOUNT'
 AND payload.source_operation = 'BASE_AMOUNT'
 AND payload.request_scope = 'BID_NOTICE'
 AND payload.deleted_at IS NULL
WHERE request.target_type = 'BASE_AMOUNT'
  AND request.status IN ('SUCCEEDED', 'NO_DATA')
  AND request.completed_at IS NOT NULL;

-- 수동 기초금액 단건 수집의 실패는 상태 이름만 믿지 않고 같은 요청의 공고별 실패 기록까지 확인한다.
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    request.bid_notice_id,
    'BASE_AMOUNT',
    failure.failed_at,
    'FAILED',
    'BASE_AMOUNT_TARGET',
    request.collection_run_id,
    request.id
FROM bid_notice_base_amount_manual_collection_requests request
JOIN nara_collection_runs collection_run
  ON collection_run.id = request.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN bid_notice_base_amount_collection_failure_events failure
  ON failure.request_key = request.request_key
 AND failure.collection_run_id = request.collection_run_id
 AND failure.bid_notice_id = request.bid_notice_id
 AND failure.target_type = request.target_type
LEFT JOIN nara_source_payload_processing_jobs failure_job
  ON failure_job.id = failure.processing_job_id
WHERE request.target_type = 'BASE_AMOUNT'
  AND request.status = 'FAILED'
  AND request.completed_at IS NOT NULL
  AND (
      (failure.failure_source = 'NARA_CALL' AND failure.processing_job_id IS NULL)
      OR (
          failure.failure_source = 'SOURCE_PAYLOAD_JOB'
          AND failure_job.payload_type = 'BASE_AMOUNT'
          AND failure_job.collection_run_id = request.collection_run_id
          AND failure_job.collection_operation = 'BASE_AMOUNT'
          AND failure_job.business_type = request.business_type
          AND failure_job.status = 'FAILED'
          AND failure_job.processed_at IS NOT NULL
          AND failure_job.deleted_at IS NULL
      )
  );

-- 기간 단위 기초금액 수집은 수집 대상 공고, 종료된 작업, 실제 원문 처리 기록이 모두 같은 수집 실행에 속해야 한다.
WITH window_job_evidence AS (
    SELECT
        payload.collection_run_id,
        payload.business_type,
        COUNT(*) AS job_count,
        COUNT(*) FILTER (
            WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
              AND job.processed_at IS NOT NULL
        ) AS terminal_job_count,
        COUNT(*) FILTER (WHERE job.status = 'PROCESSED') AS processed_job_count,
        COUNT(*) FILTER (WHERE job.status = 'FAILED') AS failed_job_count
    FROM bid_notice_base_amount_source_payloads payload
    JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
     AND job.payload_type = 'BASE_AMOUNT'
     AND job.collection_run_id = payload.collection_run_id
     AND job.collection_operation = 'BASE_AMOUNT'
     AND job.business_type = payload.business_type
     AND job.deleted_at IS NULL
    WHERE payload.request_scope = 'WINDOW'
      AND payload.collection_operation = 'BASE_AMOUNT'
      AND payload.source_operation = 'BASE_AMOUNT'
      AND payload.deleted_at IS NULL
    GROUP BY payload.collection_run_id, payload.business_type
)
INSERT INTO v102_user_publication_evidence_candidates
SELECT
    run_notice.bid_notice_id,
    'BASE_AMOUNT',
    operation.completed_at,
    CASE
        WHEN EXISTS (
            SELECT 1
            FROM bid_notice_base_amounts value
            JOIN bid_notice_base_amount_source_payloads value_payload
              ON value_payload.id = value.source_payload_id
             AND value_payload.deleted_at IS NULL
             AND value_payload.request_scope = 'WINDOW'
             AND value_payload.collection_run_id = run_notice.collection_run_id
             AND value_payload.business_type = notice.bid_type
            WHERE value.bid_notice_id = run_notice.bid_notice_id
              AND value.deleted_at IS NULL
        ) THEN 'HAS_ROWS'
        WHEN operation.status = 'COMPLETED'
         AND window_job_evidence.processed_job_count = window_job_evidence.job_count THEN 'NO_ROWS'
        WHEN operation.status = 'FAILED'
         AND window_job_evidence.failed_job_count = window_job_evidence.job_count THEN 'FAILED'
        ELSE 'UNKNOWN'
    END,
    'SOURCE_PAYLOAD_JOB',
    run_notice.collection_run_id,
    operation.id
FROM nara_collection_run_notices run_notice
JOIN bid_notices notice
  ON notice.id = run_notice.bid_notice_id
JOIN nara_collection_runs collection_run
  ON collection_run.id = run_notice.collection_run_id
 AND collection_run.deleted_at IS NULL
JOIN nara_collection_run_operations operation
  ON operation.collection_run_id = run_notice.collection_run_id
 AND operation.operation = 'BASE_AMOUNT'
 AND operation.status IN ('COMPLETED', 'PARTIALLY_FAILED', 'FAILED')
 AND operation.completed_at IS NOT NULL
 AND operation.deleted_at IS NULL
JOIN window_job_evidence
  ON window_job_evidence.collection_run_id = run_notice.collection_run_id
 AND window_job_evidence.business_type = notice.bid_type
WHERE run_notice.deleted_at IS NULL
  AND window_job_evidence.job_count > 0
  AND window_job_evidence.terminal_job_count = window_job_evidence.job_count;

-- 같은 필수 수집 항목에서 여러 기록이 발견되면 실제로 가장 먼저 끝난 한 건만 최초 시도로 저장한다.
WITH first_evidence AS (
    SELECT DISTINCT ON (candidate.bid_notice_id, candidate.requirement_type)
        candidate.bid_notice_id,
        candidate.requirement_type,
        candidate.attempted_at,
        candidate.outcome,
        candidate.evidence_kind,
        candidate.collection_run_id
    FROM v102_user_publication_evidence_candidates candidate
    ORDER BY
        candidate.bid_notice_id,
        candidate.requirement_type,
        candidate.attempted_at,
        candidate.evidence_kind,
        candidate.evidence_order
)
UPDATE bid_notice_user_publication_requirements requirement
SET first_attempted_at = first_evidence.attempted_at,
    first_outcome = first_evidence.outcome,
    evidence_kind = first_evidence.evidence_kind,
    evidence_collection_run_id = first_evidence.collection_run_id,
    updated_at = CURRENT_TIMESTAMP
FROM first_evidence
WHERE requirement.bid_notice_id = first_evidence.bid_notice_id
  AND requirement.requirement_type = first_evidence.requirement_type
  AND requirement.first_attempted_at IS NULL;

-- 업무 유형에 필요한 모든 수집을 한 번씩 시도한 공고만 공개하며, 마지막 필수 수집의 최초 시각을 공개 시작 시각으로 삼는다.
INSERT INTO bid_notice_user_publications (bid_notice_id, published_at)
SELECT
    requirement.bid_notice_id,
    MAX(requirement.first_attempted_at)
FROM bid_notice_user_publication_requirements requirement
JOIN bid_notices notice
  ON notice.id = requirement.bid_notice_id
GROUP BY requirement.bid_notice_id, notice.bid_type
HAVING COUNT(*) = CASE WHEN notice.bid_type = 'CONSTRUCTION' THEN 3 ELSE 4 END
   AND COUNT(requirement.first_attempted_at) = COUNT(*)
ON CONFLICT (bid_notice_id) DO NOTHING;
