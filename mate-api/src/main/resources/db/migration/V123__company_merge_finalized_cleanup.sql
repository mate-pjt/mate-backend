-- 성공 사건의 상태·revision을 바꾸지 않고 원본 정리만 재시도하는 독립 작업이다.
CREATE TABLE company_merge_finalized_cleanup_jobs (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL UNIQUE REFERENCES company_merge_cases(id) ON DELETE RESTRICT,
    source_company_id BIGINT NOT NULL UNIQUE REFERENCES companies(id) ON DELETE RESTRICT,
    state VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_started_at TIMESTAMPTZ,
    last_failed_at TIMESTAMPTZ,
    -- 개인정보나 저장소 key 대신 실패 분류만 보존한다.
    last_failure_code VARCHAR(40),
    -- 최초 예약 증거를 유지하여 재시작이 문서 작업 lease를 초기화하지 않는다.
    documents_scheduled_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_finalized_cleanup_state CHECK (state IN ('PENDING','PROCESSING','RETRY_WAIT','COMPLETED')),
    CONSTRAINT chk_finalized_cleanup_failure CHECK (
        (last_failed_at IS NULL AND last_failure_code IS NULL) OR
        (last_failed_at IS NOT NULL AND last_failure_code IS NOT NULL AND last_failure_code IN (
            'INELIGIBLE_SOURCE','ACTIVE_MEMBERSHIP','PROTECTED_IDENTITY','OTHER_CLEANUP',
            'PROTECTED_DOCUMENT','PURGE_ALREADY_IN_FLIGHT','DOCUMENT_LOCK_BUSY','DOCUMENTS_PENDING','PERSISTENCE_FAILURE'
        ))
    ),
    CONSTRAINT chk_finalized_cleanup_times CHECK (
        updated_at >= created_at
        AND (last_started_at IS NULL OR last_started_at BETWEEN created_at AND updated_at)
        AND (last_failed_at IS NULL OR last_failed_at BETWEEN created_at AND updated_at)
        AND (documents_scheduled_at IS NULL OR documents_scheduled_at BETWEEN created_at AND updated_at)
    ),
    CONSTRAINT chk_finalized_cleanup_lifecycle CHECK (
        (state='PENDING' AND attempt_count=0 AND next_attempt_at IS NOT NULL AND next_attempt_at=created_at
            AND lease_owner IS NULL AND lease_until IS NULL AND last_started_at IS NULL
            AND last_failed_at IS NULL AND documents_scheduled_at IS NULL AND completed_at IS NULL)
        OR (state='PROCESSING' AND attempt_count>=1 AND next_attempt_at IS NULL
            AND lease_owner IS NOT NULL AND lease_until IS NOT NULL AND last_started_at IS NOT NULL
            AND lease_until>updated_at AND completed_at IS NULL)
        OR (state='RETRY_WAIT' AND attempt_count>=1 AND next_attempt_at IS NOT NULL AND next_attempt_at>updated_at
            AND lease_owner IS NULL AND lease_until IS NULL AND last_started_at IS NOT NULL
            AND last_failed_at IS NOT NULL AND last_failed_at=updated_at AND completed_at IS NULL)
        OR (state='COMPLETED' AND attempt_count>=1 AND next_attempt_at IS NULL
            AND lease_owner IS NULL AND lease_until IS NULL AND last_started_at IS NOT NULL
            AND documents_scheduled_at IS NOT NULL AND completed_at IS NOT NULL
            AND completed_at>=documents_scheduled_at AND completed_at>=last_started_at AND completed_at=updated_at)
    )
);

-- 한정 batch의 다음 실행과 중단된 작업 인계에 각각 사용하는 부분 index다.
CREATE INDEX idx_finalized_cleanup_due ON company_merge_finalized_cleanup_jobs(next_attempt_at,id)
    WHERE state IN ('PENDING','RETRY_WAIT');
CREATE INDEX idx_finalized_cleanup_stale ON company_merge_finalized_cleanup_jobs(lease_until,id)
    WHERE state='PROCESSING';
