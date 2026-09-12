-- 원천 실패 장부와 독립적인 시도별 유한 HTTP 제출 기록이다. 실행권은 호출 전에 저장한다.
CREATE TABLE nara_range_attempt_dispatches (
    attempt_id BIGINT PRIMARY KEY REFERENCES nara_range_collection_attempts(id),
    state VARCHAR(20) NOT NULL CHECK (state IN ('READY', 'RECONCILING', 'CONFIRMED', 'CLOSED')),
    post_count INTEGER NOT NULL DEFAULT 0 CHECK (post_count BETWEEN 0 AND 3),
    get_count INTEGER NOT NULL DEFAULT 0 CHECK (get_count BETWEEN 0 AND 6),
    submission_deadline_at TIMESTAMPTZ CHECK (isfinite(submission_deadline_at)),
    next_action_at TIMESTAMPTZ NOT NULL CHECK (isfinite(next_action_at)),
    token UUID,
    token_expires_at TIMESTAMPTZ CHECK (isfinite(token_expires_at)),
    action VARCHAR(10) CHECK (action IN ('POST', 'GET')),
    CHECK ((token IS NULL AND token_expires_at IS NULL AND action IS NULL)
        OR (token IS NOT NULL AND token_expires_at IS NOT NULL AND action IS NOT NULL
            AND submission_deadline_at IS NOT NULL AND token_expires_at <= submission_deadline_at)),
    CHECK ((post_count = 0 AND get_count = 0 AND submission_deadline_at IS NULL)
        OR (post_count > 0 AND submission_deadline_at IS NOT NULL))
);
CREATE INDEX idx_nara_range_dispatch_due ON nara_range_attempt_dispatches(next_action_at, attempt_id)
    WHERE state IN ('READY', 'RECONCILING');

-- 마감/횟수는 복원·새 실행권 발급으로 초기화하거나 연장할 수 없다.
CREATE FUNCTION preserve_nara_range_dispatch_budget() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.attempt_id <> OLD.attempt_id OR NEW.post_count < OLD.post_count OR NEW.get_count < OLD.get_count
        OR (OLD.submission_deadline_at IS NOT NULL AND NEW.submission_deadline_at IS DISTINCT FROM OLD.submission_deadline_at)
        OR (OLD.state IN ('CONFIRMED', 'CLOSED') AND NEW IS DISTINCT FROM OLD) THEN
        RAISE EXCEPTION 'range dispatch identity and budget are immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_nara_range_dispatch_budget BEFORE UPDATE ON nara_range_attempt_dispatches
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_dispatch_budget();

-- 서버가 운영상 종료한 이유다. worker 보고·원천 실패 또는 검증 성공을 합성하지 않는다.
CREATE TABLE nara_range_target_operational_closures (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL REFERENCES nara_range_collection_targets(id),
    attempt_id BIGINT,
    reason VARCHAR(30) NOT NULL CHECK (reason IN
        ('QUEUE_EXPIRED', 'LEASE_EXPIRED', 'HARD_DEADLINE', 'RESET', 'DISPATCH_EXHAUSTED', 'DISPATCH_REJECTED', 'POLICY_REVIEW')),
    closed_at TIMESTAMPTZ NOT NULL CHECK (isfinite(closed_at)),
    FOREIGN KEY (attempt_id, target_id) REFERENCES nara_range_collection_attempts(id, target_id),
    UNIQUE NULLS NOT DISTINCT (target_id, attempt_id)
);
CREATE FUNCTION preserve_nara_range_operational_closure() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'range operational closure is immutable' USING ERRCODE = '23514';
END;
$$;
CREATE TRIGGER trg_nara_range_operational_closure BEFORE UPDATE OR DELETE ON nara_range_target_operational_closures
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_operational_closure();
CREATE INDEX idx_nara_range_active_queue_deadline ON nara_range_collection_targets(queue_deadline_at, id)
    WHERE status IN ('QUEUED', 'RUNNING', 'RETRY_WAIT');
