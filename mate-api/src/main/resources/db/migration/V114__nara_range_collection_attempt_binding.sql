-- 실제 target에 준비한 논리 시도다. 준비 자체는 dispatch 성공이나 run 생성을 뜻하지 않는다.
CREATE TABLE nara_range_collection_attempts (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL REFERENCES nara_range_collection_targets(id),
    -- 처음 준비한 대상 identity를 보존한다. 부모 요청이나 대상의 이후 변경으로 실행 범위를 바꾸지 않는다.
    request_id BIGINT NOT NULL REFERENCES nara_range_collection_requests(id),
    window_start TIMESTAMPTZ NOT NULL,
    window_end_exclusive TIMESTAMPTZ NOT NULL,
    page_size INTEGER NOT NULL CHECK (page_size BETWEEN 1 AND 1000),
    queue_deadline_at TIMESTAMPTZ NOT NULL CHECK (isfinite(queue_deadline_at)),
    attempt_number INTEGER NOT NULL CHECK (attempt_number > 0),
    dag_run_id TEXT GENERATED ALWAYS AS ('mate_range_attempt_'::text || id::text) STORED NOT NULL UNIQUE,
    collection_run_key TEXT GENERATED ALWAYS AS ('mate-range-attempt:'::text || id::text) STORED NOT NULL UNIQUE,
    prepared_at TIMESTAMPTZ NOT NULL CHECK (isfinite(prepared_at)),
    status VARCHAR(30) NOT NULL CHECK (status IN ('PREPARED', 'CLAIMED')),
    claim_key UUID,
    claim_generation BIGINT CHECK (claim_generation > 0),
    claimed_at TIMESTAMPTZ CHECK (isfinite(claimed_at)),
    lease_expires_at TIMESTAMPTZ CHECK (isfinite(lease_expires_at)),
    processing_deadline_at TIMESTAMPTZ CHECK (isfinite(processing_deadline_at)),
    collection_run_id BIGINT UNIQUE REFERENCES nara_collection_runs(id),
    UNIQUE (target_id, attempt_number),
    UNIQUE (id, target_id),
    CHECK (isfinite(window_start) AND isfinite(window_end_exclusive) AND window_start < window_end_exclusive),
    CHECK (date_trunc('minute', window_start) = window_start AND date_trunc('minute', window_end_exclusive) = window_end_exclusive),
    CHECK (window_end_exclusive - window_start <= INTERVAL '1 day'),
    CHECK ((window_start AT TIME ZONE 'Asia/Seoul')::date = ((window_end_exclusive - INTERVAL '1 microsecond') AT TIME ZONE 'Asia/Seoul')::date),
    CHECK ((status = 'PREPARED' AND claim_key IS NULL AND claim_generation IS NULL AND claimed_at IS NULL
            AND lease_expires_at IS NULL AND processing_deadline_at IS NULL AND collection_run_id IS NULL)
        OR (status = 'CLAIMED' AND claim_key IS NOT NULL AND claim_generation IS NOT NULL AND claimed_at IS NOT NULL
            AND lease_expires_at IS NOT NULL AND processing_deadline_at IS NOT NULL AND collection_run_id IS NOT NULL
            AND prepared_at <= claimed_at AND claimed_at < lease_expires_at AND lease_expires_at <= processing_deadline_at))
);

-- claim 당시 그룹별 정책 순서다. 같은 group guard 잠금 아래 읽으며 timestamp나 attempt PK로 대체하지 않는다.
CREATE TABLE nara_range_collection_attempt_groups (
    attempt_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    claim_reset_watermark BIGINT CHECK (claim_reset_watermark >= 0),
    PRIMARY KEY (attempt_id, source_operation, query_type),
    FOREIGN KEY (attempt_id, target_id) REFERENCES nara_range_collection_attempts(id, target_id),
    FOREIGN KEY (target_id, source_operation, query_type)
        REFERENCES nara_range_collection_target_groups(target_id, source_operation, query_type)
);

-- QUEUED는 미준비 또는 PREPARED, RUNNING은 최초 claim과 실제 run 연결 이후다. operation PENDING과 별개다.
ALTER TABLE nara_range_collection_targets
    DROP CONSTRAINT nara_range_collection_targets_status_check,
    ADD COLUMN current_attempt_id BIGINT,
    ADD CONSTRAINT chk_nara_range_target_status CHECK (status IN ('QUEUED', 'RUNNING')),
    ADD CONSTRAINT chk_nara_range_running_attempt CHECK (status <> 'RUNNING' OR current_attempt_id IS NOT NULL),
    ADD CONSTRAINT fk_nara_range_current_attempt FOREIGN KEY (current_attempt_id, id)
        REFERENCES nara_range_collection_attempts(id, target_id);

-- 최초 연결 후 같은 key 재응답도 run·generation·시각을 덮어쓰지 못한다.
CREATE FUNCTION preserve_nara_range_attempt_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id, NEW.target_id, NEW.request_id, NEW.window_start, NEW.window_end_exclusive, NEW.page_size,
            NEW.queue_deadline_at, NEW.attempt_number, NEW.prepared_at)
        IS DISTINCT FROM ROW(OLD.id, OLD.target_id, OLD.request_id, OLD.window_start, OLD.window_end_exclusive, OLD.page_size,
            OLD.queue_deadline_at, OLD.attempt_number, OLD.prepared_at) THEN
        RAISE EXCEPTION 'range attempt identity is immutable' USING ERRCODE = '23514';
    END IF;
    IF OLD.collection_run_id IS NOT NULL AND
        ROW(NEW.collection_run_id, NEW.claim_key, NEW.claim_generation, NEW.claimed_at, NEW.lease_expires_at, NEW.processing_deadline_at)
        IS DISTINCT FROM
        ROW(OLD.collection_run_id, OLD.claim_key, OLD.claim_generation, OLD.claimed_at, OLD.lease_expires_at, OLD.processing_deadline_at) THEN
        RAISE EXCEPTION 'range attempt binding is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_nara_range_attempt_binding BEFORE UPDATE ON nara_range_collection_attempts
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_attempt_binding();

-- 처리권의 그룹과 최초 정책 순서도 고정한다. NULL은 아직 claim하지 않은 상태이며 최초값 뒤에는 되돌리지 않는다.
CREATE FUNCTION preserve_nara_range_attempt_group_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.attempt_id, NEW.target_id, NEW.source_operation, NEW.query_type)
        IS DISTINCT FROM ROW(OLD.attempt_id, OLD.target_id, OLD.source_operation, OLD.query_type) THEN
        RAISE EXCEPTION 'range attempt group identity is immutable' USING ERRCODE = '23514';
    END IF;
    IF OLD.claim_reset_watermark IS NOT NULL AND NEW.claim_reset_watermark IS DISTINCT FROM OLD.claim_reset_watermark THEN
        RAISE EXCEPTION 'range attempt policy watermark is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_nara_range_attempt_group_binding BEFORE UPDATE ON nara_range_collection_attempt_groups
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_attempt_group_binding();

-- 실제 attempt 존재만 보장한다. event window와 인증 범위의 일치는 terminal writer가 검증한다.
ALTER TABLE nara_range_collection_policy_events
    ADD CONSTRAINT fk_nara_range_policy_attempt FOREIGN KEY (attempt_id) REFERENCES nara_range_collection_attempts(id);
