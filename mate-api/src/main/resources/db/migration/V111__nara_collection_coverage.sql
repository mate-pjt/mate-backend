-- 명시적으로 요청된 실행만 증거 계획을 가진다. 기존 run은 소급 인증하지 않는다.
CREATE TABLE nara_collection_coverage_plans (
    collection_run_id BIGINT PRIMARY KEY REFERENCES nara_collection_runs(id),
    version INTEGER NOT NULL CHECK (version = 1),
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    page_size INTEGER NOT NULL CHECK (page_size BETWEEN 1 AND 1000),
    CHECK (window_start < window_end_exclusive),
    CHECK (window_end_exclusive - window_start <= INTERVAL '31 days'),
    CHECK (date_trunc('minute', window_start) = window_start),
    CHECK (date_trunc('minute', window_end_exclusive) = window_end_exclusive)
);

-- 지원 6개 중 명시적으로 선택된 부분집합이다. 실행의 예상 그룹은 생성 후 변경하지 않는다.
CREATE TABLE nara_collection_coverage_groups (
    collection_run_id BIGINT NOT NULL REFERENCES nara_collection_coverage_plans(collection_run_id),
    source_operation VARCHAR(100) NOT NULL CHECK (source_operation IN ('GET_BID_PBLANC_LIST_INFO_CNSTWK', 'GET_BID_PBLANC_LIST_INFO_THNG', 'GET_BID_PBLANC_LIST_INFO_SERVC')),
    query_type VARCHAR(30) NOT NULL CHECK (query_type IN ('REGISTERED_AT', 'CHANGED_AT')),
    PRIMARY KEY (collection_run_id, source_operation, query_type)
);
CREATE INDEX idx_nara_coverage_plan_window ON nara_collection_coverage_plans(window_start, window_end_exclusive);

-- 원문 사본이 아닌 그 원문에서 추출한 typed 증거다. 잘못된 응답도 bounded 사유로 보존한다.
CREATE TABLE nara_collection_coverage_pages (
    processing_job_id BIGINT PRIMARY KEY REFERENCES nara_source_payload_processing_jobs(id),
    source_payload_id BIGINT NOT NULL UNIQUE REFERENCES bid_notice_source_payloads(id),
    collection_run_id BIGINT NOT NULL REFERENCES nara_collection_coverage_plans(collection_run_id),
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    request_page INTEGER NOT NULL,
    request_page_size INTEGER,
    window_start TIMESTAMPTZ,
    window_end_exclusive TIMESTAMPTZ,
    response_page INTEGER,
    response_page_size INTEGER,
    total_count BIGINT CHECK (total_count >= 0),
    row_identities TEXT[] NOT NULL,
    payload_fingerprint VARCHAR(64) NOT NULL CHECK (length(payload_fingerprint) = 64),
    invalid_reason VARCHAR(50),
    -- 명시적인 원천 03 응답은 제공되지 않은 response page/size를 NULL로 보존한다.
    response_kind VARCHAR(30) NOT NULL CHECK (response_kind IN ('PAGE', 'EXPLICIT_NO_DATA')),
    UNIQUE (collection_run_id, source_operation, query_type, request_page)
);

-- 전체 페이지와 정상 처리 검증에 통과한 그룹만 완료·실패 확정 transaction에서 기록한다.
CREATE TABLE nara_collection_coverage_verifications (
    collection_run_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    verified_at TIMESTAMPTZ NOT NULL,
    page_count INTEGER NOT NULL CHECK (page_count > 0),
    total_count BIGINT NOT NULL CHECK (total_count >= 0),
    PRIMARY KEY (collection_run_id, source_operation, query_type),
    FOREIGN KEY (collection_run_id, source_operation, query_type)
        REFERENCES nara_collection_coverage_groups(collection_run_id, source_operation, query_type)
);
