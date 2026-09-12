-- 최초 claim의 시각은 그대로 보존하고 현재 유효 기한과 마지막 갱신 응답만 별도로 저장한다.
ALTER TABLE nara_range_collection_attempts
    ADD COLUMN current_lease_expires_at TIMESTAMPTZ,
    ADD COLUMN renewal_sequence BIGINT NOT NULL DEFAULT 0 CHECK (renewal_sequence >= 0),
    ADD COLUMN last_renewal_key UUID,
    ADD COLUMN last_renewed_at TIMESTAMPTZ;

UPDATE nara_range_collection_attempts
SET current_lease_expires_at = lease_expires_at
WHERE status = 'CLAIMED';

ALTER TABLE nara_range_collection_attempts
    ADD CONSTRAINT chk_nara_range_current_lease CHECK (
        (status = 'PREPARED' AND current_lease_expires_at IS NULL AND renewal_sequence = 0)
        OR (status = 'CLAIMED' AND current_lease_expires_at IS NOT NULL AND isfinite(current_lease_expires_at)
            AND current_lease_expires_at >= lease_expires_at AND current_lease_expires_at <= processing_deadline_at
            AND (renewal_sequence <> 0 OR current_lease_expires_at = lease_expires_at))),
    ADD CONSTRAINT chk_nara_range_last_renewal CHECK (
        (renewal_sequence = 0 AND last_renewal_key IS NULL AND last_renewed_at IS NULL)
        OR (renewal_sequence > 0 AND last_renewal_key IS NOT NULL AND last_renewed_at IS NOT NULL
            AND isfinite(last_renewed_at) AND last_renewed_at >= claimed_at AND last_renewed_at < current_lease_expires_at));

-- 같은 수락 번호는 원래 응답만 보존한다. 새 번호는 정확히 한 단계 증가하며 lease를 줄이지 않는다.
CREATE FUNCTION preserve_nara_range_lease_renewal() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.current_lease_expires_at IS NOT NULL
        AND (NEW.current_lease_expires_at IS NULL OR NEW.current_lease_expires_at < OLD.current_lease_expires_at) THEN
        RAISE EXCEPTION 'range current lease cannot decrease' USING ERRCODE = '23514';
    END IF;
    IF NEW.renewal_sequence = OLD.renewal_sequence THEN
        IF ROW(NEW.last_renewal_key, NEW.last_renewed_at) IS DISTINCT FROM ROW(OLD.last_renewal_key, OLD.last_renewed_at)
            OR (OLD.current_lease_expires_at IS NOT NULL AND NEW.current_lease_expires_at IS DISTINCT FROM OLD.current_lease_expires_at) THEN
            RAISE EXCEPTION 'range renewal replay is immutable' USING ERRCODE = '23514';
        END IF;
    ELSIF OLD.status <> 'CLAIMED' OR NEW.renewal_sequence < OLD.renewal_sequence THEN
        RAISE EXCEPTION 'range renewal sequence must advance once' USING ERRCODE = '23514';
    ELSIF NEW.renewal_sequence - OLD.renewal_sequence <> 1 THEN
        RAISE EXCEPTION 'range renewal sequence must advance once' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_nara_range_lease_renewal BEFORE UPDATE ON nara_range_collection_attempts
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_lease_renewal();
