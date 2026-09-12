-- 전체 원천 그룹의 동일 예약·정책 확정 순서를 직렬화한다. sequence는 PK나 timestamp 순서가 아니다.
CREATE TABLE nara_range_collection_group_guards (
    source_operation VARCHAR(100) NOT NULL CHECK (source_operation IN ('GET_BID_PBLANC_LIST_INFO_CNSTWK', 'GET_BID_PBLANC_LIST_INFO_THNG', 'GET_BID_PBLANC_LIST_INFO_SERVC')),
    query_type VARCHAR(30) NOT NULL CHECK (query_type IN ('REGISTERED_AT', 'CHANGED_AT')),
    policy_sequence BIGINT NOT NULL DEFAULT 0 CHECK (policy_sequence >= 0),
    PRIMARY KEY (source_operation, query_type)
);
INSERT INTO nara_range_collection_group_guards(source_operation, query_type)
SELECT operation, query_type
FROM unnest(ARRAY['GET_BID_PBLANC_LIST_INFO_CNSTWK', 'GET_BID_PBLANC_LIST_INFO_THNG', 'GET_BID_PBLANC_LIST_INFO_SERVC']) operation
CROSS JOIN unnest(ARRAY['REGISTERED_AT', 'CHANGED_AT']) query_type;

-- 실제 service principal별 신규 접수 한도를 검사할 때 group보다 먼저 잠근다.
CREATE TABLE nara_range_collection_actor_guards (
    actor VARCHAR(200) PRIMARY KEY CHECK (length(trim(actor)) > 0)
);

-- 접수 당시 본문·선택·판정 합계는 변경하지 않는다. 동일 key 재응답은 TTL·quota와 별개다.
CREATE TABLE nara_range_collection_requests (
    id BIGSERIAL PRIMARY KEY,
    request_key VARCHAR(36) NOT NULL UNIQUE CHECK (request_key ~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'),
    body_fingerprint VARCHAR(64) NOT NULL CHECK (body_fingerprint ~ '^[0-9a-f]{64}$'),
    actor VARCHAR(200) NOT NULL REFERENCES nara_range_collection_actor_guards(actor),
    accepted_at TIMESTAMPTZ NOT NULL CHECK (isfinite(accepted_at)),
    status VARCHAR(30) NOT NULL CHECK (status IN ('ACCEPTED', 'NO_ACTION')),
    mode VARCHAR(30) NOT NULL CHECK (mode IN ('MISSING_ONLY', 'FORCE')),
    page_size INTEGER NOT NULL CHECK (page_size BETWEEN 1 AND 1000),
    reason VARCHAR(500) NOT NULL CHECK (length(trim(reason)) > 0),
    force_confirmed BOOLEAN NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    selected_seconds BIGINT NOT NULL CHECK (selected_seconds > 0),
    accepted_seconds BIGINT NOT NULL CHECK (accepted_seconds >= 0),
    excluded_seconds BIGINT NOT NULL CHECK (excluded_seconds >= 0),
    conflicting_seconds BIGINT NOT NULL CHECK (conflicting_seconds >= 0),
    selected_interval_count INTEGER NOT NULL CHECK (selected_interval_count BETWEEN 1 AND 6),
    accepted_interval_count INTEGER NOT NULL CHECK (accepted_interval_count >= 0),
    excluded_interval_count INTEGER NOT NULL CHECK (excluded_interval_count >= 0),
    conflicting_interval_count INTEGER NOT NULL CHECK (conflicting_interval_count >= 0),
    target_count INTEGER NOT NULL CHECK (target_count BETWEEN 0 AND 1000),
    selection_fully_scheduled BOOLEAN NOT NULL,
    CHECK (window_start < window_end_exclusive AND window_end_exclusive - window_start <= INTERVAL '31 days'),
    CHECK (window_start >= TIMESTAMPTZ '1999-12-31 15:00:00+00' AND window_end_exclusive < TIMESTAMPTZ '9998-12-31 15:00:00+00'),
    CHECK (date_trunc('minute', window_start) = window_start AND date_trunc('minute', window_end_exclusive) = window_end_exclusive),
    CHECK (selected_seconds = accepted_seconds + excluded_seconds + conflicting_seconds),
    CHECK (selected_interval_count + accepted_interval_count + excluded_interval_count + conflicting_interval_count <= 10000),
    CHECK (force_confirmed = (mode = 'FORCE')),
    CHECK (selection_fully_scheduled = (selected_seconds = accepted_seconds)),
    CHECK ((status = 'ACCEPTED' AND target_count > 0 AND accepted_seconds > 0)
        OR (status = 'NO_ACTION' AND mode = 'MISSING_ONLY' AND target_count = 0 AND accepted_seconds = 0 AND conflicting_seconds = 0 AND excluded_seconds = selected_seconds))
);
CREATE INDEX idx_nara_range_request_actor_time ON nara_range_collection_requests(actor, accepted_at DESC);
CREATE INDEX idx_nara_range_request_actor_active ON nara_range_collection_requests(actor, status) WHERE status = 'ACCEPTED';
CREATE INDEX idx_nara_range_request_recent ON nara_range_collection_requests(accepted_at DESC, id DESC);

-- 하나의 실제 일별 window다. QUEUED는 attempt/run이 아직 없다는 뜻이며 가상 실행을 만들지 않는다.
CREATE TABLE nara_range_collection_targets (
    id BIGSERIAL PRIMARY KEY,
    request_id BIGINT NOT NULL REFERENCES nara_range_collection_requests(id),
    ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    status VARCHAR(30) NOT NULL CHECK (status = 'QUEUED'),
    queue_deadline_at TIMESTAMPTZ NOT NULL CHECK (isfinite(queue_deadline_at)),
    UNIQUE (request_id, ordinal),
    UNIQUE (id, window_start, window_end_exclusive),
    CHECK (isfinite(window_start) AND isfinite(window_end_exclusive) AND window_start < window_end_exclusive),
    CHECK (date_trunc('minute', window_start) = window_start AND date_trunc('minute', window_end_exclusive) = window_end_exclusive)
);

-- 같은 group 잠금 아래 실제 overlap을 확인한 뒤 HELD를 저장한다. 기한만으로 예약을 해제하지 않는다.
CREATE TABLE nara_range_collection_target_groups (
    target_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    reservation_status VARCHAR(30) NOT NULL CHECK (reservation_status IN ('HELD', 'RELEASED', 'NEEDS_REVIEW')),
    PRIMARY KEY (target_id, source_operation, query_type),
    FOREIGN KEY (source_operation, query_type) REFERENCES nara_range_collection_group_guards(source_operation, query_type),
    FOREIGN KEY (target_id, window_start, window_end_exclusive) REFERENCES nara_range_collection_targets(id, window_start, window_end_exclusive)
);
CREATE INDEX idx_nara_range_group_overlap ON nara_range_collection_target_groups(source_operation, query_type, window_start, window_end_exclusive)
    WHERE reservation_status IN ('HELD', 'NEEDS_REVIEW');

-- 원선택과 접수 당시 분류를 복원한다. 현재 근거로 과거 계획을 다시 계산하지 않는다.
CREATE TABLE nara_range_collection_request_intervals (
    request_id BIGINT NOT NULL REFERENCES nara_range_collection_requests(id),
    ordinal INTEGER NOT NULL CHECK (ordinal >= 0),
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    kind VARCHAR(30) NOT NULL CHECK (kind IN ('SELECTED', 'ACCEPTED', 'EXCLUDED', 'CONFLICTING')),
    reason VARCHAR(30) CHECK (reason IN ('ALREADY_VERIFIED', 'BACKOFF', 'NEEDS_REVIEW', 'RESERVED')),
    failure_count INTEGER CHECK (failure_count >= 0),
    next_eligible_at TIMESTAMPTZ CHECK (isfinite(next_eligible_at)),
    conflicting_target_id BIGINT REFERENCES nara_range_collection_targets(id),
    reservation_status VARCHAR(30) CHECK (reservation_status IN ('HELD', 'NEEDS_REVIEW')),
    PRIMARY KEY (request_id, ordinal),
    FOREIGN KEY (source_operation, query_type) REFERENCES nara_range_collection_group_guards(source_operation, query_type),
    CHECK (isfinite(window_start) AND isfinite(window_end_exclusive) AND window_start < window_end_exclusive),
    CHECK (date_trunc('minute', window_start) = window_start AND date_trunc('minute', window_end_exclusive) = window_end_exclusive),
    CHECK ((kind IN ('SELECTED', 'ACCEPTED') AND reason IS NULL AND conflicting_target_id IS NULL AND reservation_status IS NULL)
        OR (kind = 'EXCLUDED' AND reason IS NOT NULL AND reason IN ('ALREADY_VERIFIED', 'BACKOFF', 'NEEDS_REVIEW') AND conflicting_target_id IS NULL AND reservation_status IS NULL)
        OR (kind = 'CONFLICTING' AND reason IS NOT NULL AND reason IN ('RESERVED', 'NEEDS_REVIEW') AND conflicting_target_id IS NOT NULL AND reservation_status IS NOT NULL))
);

-- 불변 실패/reset 이력이다. 같은 group 잠금 안에서 배정한 sequence만 시간적 정책 순서로 사용한다.
CREATE TABLE nara_range_collection_policy_events (
    event_id VARCHAR(200) PRIMARY KEY CHECK (length(trim(event_id)) > 0),
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    policy_sequence BIGINT NOT NULL CHECK (policy_sequence > 0),
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    event_type VARCHAR(30) NOT NULL CHECK (event_type IN ('FAILED', 'VERIFIED_SUCCESS', 'ADMIN_RESUMED')),
    confirmed_at TIMESTAMPTZ NOT NULL CHECK (isfinite(confirmed_at)),
    -- 시도 테이블을 도입하는 additive migration에서 실제 attempt FK를 연결한다.
    attempt_id BIGINT CHECK (attempt_id > 0),
    verification_run_id BIGINT,
    UNIQUE (source_operation, query_type, policy_sequence),
    FOREIGN KEY (source_operation, query_type) REFERENCES nara_range_collection_group_guards(source_operation, query_type),
    -- 인증 존재·그룹만 보호한다. event window와 실제 인증 plan 범위 대조는 terminal writer의 책임이다.
    FOREIGN KEY (verification_run_id, source_operation, query_type) REFERENCES nara_collection_coverage_verifications(collection_run_id, source_operation, query_type),
    CHECK (isfinite(window_start) AND isfinite(window_end_exclusive) AND window_start < window_end_exclusive),
    CHECK (date_trunc('minute', window_start) = window_start AND date_trunc('minute', window_end_exclusive) = window_end_exclusive),
    CHECK ((event_type = 'FAILED' AND attempt_id IS NOT NULL AND verification_run_id IS NULL)
        OR (event_type = 'VERIFIED_SUCCESS' AND attempt_id IS NOT NULL AND verification_run_id IS NOT NULL AND confirmed_at >= window_end_exclusive)
        OR (event_type = 'ADMIN_RESUMED' AND attempt_id IS NULL AND verification_run_id IS NULL))
);
CREATE UNIQUE INDEX uq_nara_range_policy_attempt_terminal ON nara_range_collection_policy_events(source_operation, query_type, attempt_id) WHERE attempt_id IS NOT NULL;
CREATE INDEX idx_nara_range_policy_overlap ON nara_range_collection_policy_events(source_operation, query_type, window_start, window_end_exclusive);
