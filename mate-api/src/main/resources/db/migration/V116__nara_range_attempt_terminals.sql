-- Binding 단계는 PREPARED/CLAIMED로 유지한다. 종료 사실은 한 attempt당 한 영수증으로 별도 고정한다.
ALTER TABLE nara_range_collection_attempts
    ADD CONSTRAINT uq_nara_range_terminal_owner
        UNIQUE (id, target_id, request_id, collection_run_id, claim_key, claim_generation);

CREATE TABLE nara_range_attempt_terminals (
    attempt_id BIGINT PRIMARY KEY,
    target_id BIGINT NOT NULL,
    request_id BIGINT NOT NULL,
    collection_run_id BIGINT NOT NULL,
    claim_key UUID NOT NULL,
    generation BIGINT NOT NULL CHECK (generation > 0),
    outcome VARCHAR(30) NOT NULL CHECK (outcome IN ('SUCCEEDED', 'FAILED')),
    terminal_at TIMESTAMPTZ NOT NULL CHECK (isfinite(terminal_at)),
    target_status VARCHAR(30) NOT NULL CHECK (target_status IN ('SUCCEEDED', 'RETRY_WAIT', 'NEEDS_REVIEW')),
    UNIQUE (attempt_id, collection_run_id),
    FOREIGN KEY (attempt_id, target_id, request_id, collection_run_id, claim_key, generation)
        REFERENCES nara_range_collection_attempts(id, target_id, request_id, collection_run_id, claim_key, claim_generation),
    CHECK ((outcome = 'SUCCEEDED' AND target_status = 'SUCCEEDED')
        OR (outcome = 'FAILED' AND target_status IN ('RETRY_WAIT', 'NEEDS_REVIEW')))
);

-- 보고하지 않은 그룹도 결과를 기록하되 UNCONFIRMED를 실패로 가산하지 않는다.
-- ordinal의 유한 범위와 unique가 최대 6개를 제한한다. 전체 expectedGroups 일치는 writer가 검산한다.
CREATE TABLE nara_range_attempt_terminal_groups (
    attempt_id BIGINT NOT NULL,
    collection_run_id BIGINT NOT NULL,
    ordinal INTEGER NOT NULL CHECK (ordinal BETWEEN 1 AND 6),
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    reported_failure_kind VARCHAR(40) CHECK (reported_failure_kind IN ('SOURCE_RETRIES_EXHAUSTED', 'NORMALIZATION_FAILED')),
    outcome VARCHAR(30) NOT NULL CHECK (outcome IN ('VERIFIED', 'SOURCE_FAILED', 'NORMALIZATION_FAILED', 'UNCONFIRMED')),
    max_consecutive_failure_count INTEGER NOT NULL CHECK (max_consecutive_failure_count >= 0),
    next_eligible_at TIMESTAMPTZ CHECK (isfinite(next_eligible_at)),
    verification_run_id BIGINT,
    PRIMARY KEY (attempt_id, source_operation, query_type),
    UNIQUE (attempt_id, ordinal),
    FOREIGN KEY (attempt_id, collection_run_id) REFERENCES nara_range_attempt_terminals(attempt_id, collection_run_id),
    FOREIGN KEY (attempt_id, source_operation, query_type)
        REFERENCES nara_range_collection_attempt_groups(attempt_id, source_operation, query_type),
    FOREIGN KEY (verification_run_id, source_operation, query_type)
        REFERENCES nara_collection_coverage_verifications(collection_run_id, source_operation, query_type),
    CHECK ((outcome = 'VERIFIED' AND reported_failure_kind IS NULL AND verification_run_id IS NOT NULL
            AND verification_run_id = collection_run_id AND max_consecutive_failure_count = 0 AND next_eligible_at IS NULL)
        OR (outcome = 'UNCONFIRMED' AND reported_failure_kind IS NULL AND verification_run_id IS NULL AND next_eligible_at IS NULL)
        OR (outcome = 'SOURCE_FAILED' AND reported_failure_kind IS NOT NULL AND reported_failure_kind = 'SOURCE_RETRIES_EXHAUSTED'
            AND verification_run_id IS NULL AND max_consecutive_failure_count > 0)
        OR (outcome = 'NORMALIZATION_FAILED' AND reported_failure_kind IS NOT NULL AND reported_failure_kind = 'NORMALIZATION_FAILED'
            AND verification_run_id IS NULL AND max_consecutive_failure_count > 0)),
    CHECK (outcome NOT IN ('SOURCE_FAILED', 'NORMALIZATION_FAILED')
        OR (max_consecutive_failure_count BETWEEN 1 AND 3 AND next_eligible_at IS NOT NULL)
        OR (max_consecutive_failure_count >= 4 AND next_eligible_at IS NULL))
);

-- 종료 시각·결과는 재전송으로 바꾸지 않는다. 이 기능은 이력 삭제나 키 재사용을 제공하지 않는다.
CREATE FUNCTION preserve_nara_range_terminal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'range terminal receipt is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER trg_nara_range_terminal_immutable BEFORE UPDATE OR DELETE ON nara_range_attempt_terminals
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_terminal();
CREATE TRIGGER trg_nara_range_terminal_group_immutable BEFORE UPDATE OR DELETE ON nara_range_attempt_terminal_groups
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_terminal();

-- 성공·검토 필요는 예약을 해제한다. RETRY_WAIT는 같은 접수의 복구 대기이므로 active에 포함한다.
ALTER TABLE nara_range_collection_targets
    DROP CONSTRAINT chk_nara_range_target_status,
    ADD CONSTRAINT chk_nara_range_target_status CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'RETRY_WAIT', 'NEEDS_REVIEW')),
    ADD CONSTRAINT chk_nara_range_terminal_attempt CHECK (status NOT IN ('SUCCEEDED', 'RETRY_WAIT') OR current_attempt_id IS NOT NULL);
CREATE INDEX idx_nara_range_target_active_request ON nara_range_collection_targets(request_id, status);
