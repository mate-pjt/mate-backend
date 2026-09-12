-- 접수된 과거 범위는 실행 실패·dispatch 실패와 독립적으로 남는다. 가상 실행을 만들지 않는다.
CREATE TABLE nara_collection_coverage_managed_scopes (
    id BIGSERIAL PRIMARY KEY,
    origin_kind VARCHAR(30) NOT NULL CHECK (origin_kind IN ('DIRECT_BACKFILL_RUN', 'BACKFILL_REQUEST')),
    origin_key VARCHAR(200) NOT NULL,
    source_operation VARCHAR(100) NOT NULL CHECK (source_operation IN ('GET_BID_PBLANC_LIST_INFO_CNSTWK', 'GET_BID_PBLANC_LIST_INFO_THNG', 'GET_BID_PBLANC_LIST_INFO_SERVC')),
    query_type VARCHAR(30) NOT NULL CHECK (query_type IN ('REGISTERED_AT', 'CHANGED_AT')),
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL,
    CHECK (window_start < window_end_exclusive),
    CHECK (date_trunc('minute', window_start) = window_start),
    CHECK (date_trunc('minute', window_end_exclusive) = window_end_exclusive),
    -- 같은 접수와 그룹의 범위는 불변이며 최초 접수 시각도 바꾸지 않는다.
    UNIQUE (origin_kind, origin_key, source_operation, query_type)
);
CREATE INDEX idx_nara_coverage_scope_window ON nara_collection_coverage_managed_scopes(window_start, window_end_exclusive);

-- 이미 수락된 명시적 BACKFILL도 같은 출처 키로 한 번만 등록한다. legacy 범위는 추정하지 않는다.
INSERT INTO nara_collection_coverage_managed_scopes
    (origin_kind, origin_key, source_operation, query_type, window_start, window_end_exclusive, accepted_at)
SELECT 'DIRECT_BACKFILL_RUN', CAST(r.id AS VARCHAR), g.source_operation, g.query_type,
       p.window_start, p.window_end_exclusive, r.started_at
FROM nara_collection_coverage_plans p
JOIN nara_collection_runs r ON r.id = p.collection_run_id
JOIN nara_collection_coverage_groups g ON g.collection_run_id = p.collection_run_id
WHERE r.collection_mode = 'BACKFILL' AND r.deleted_at IS NULL;
