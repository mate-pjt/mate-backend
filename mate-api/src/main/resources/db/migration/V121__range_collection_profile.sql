-- 과거 접수와 시도는 목록 전용으로 유지하고 신규 상세 목적은 시도까지 동일하게 고정한다.
ALTER TABLE nara_range_collection_requests
    ADD COLUMN collection_profile VARCHAR(40) NOT NULL DEFAULT 'LIST_ONLY',
    ADD CONSTRAINT ck_nara_range_request_profile
        CHECK (collection_profile IN ('LIST_ONLY', 'LIST_WITH_DETAILS')),
    ADD CONSTRAINT ck_nara_range_request_detail_mode
        CHECK (collection_profile = 'LIST_ONLY' OR mode = 'FORCE'),
    ADD CONSTRAINT uq_nara_range_request_profile UNIQUE (id, collection_profile);

ALTER TABLE nara_range_collection_attempts
    ADD COLUMN collection_profile VARCHAR(40) NOT NULL DEFAULT 'LIST_ONLY',
    ADD CONSTRAINT fk_nara_range_attempt_request_profile
        FOREIGN KEY (request_id, collection_profile)
        REFERENCES nara_range_collection_requests (id, collection_profile);

COMMENT ON COLUMN nara_range_collection_requests.collection_profile IS
    '접수한 수집 목적. 목록 인증 여부와 상세 값 공개 여부는 별도로 판정한다.';
COMMENT ON COLUMN nara_range_collection_attempts.collection_profile IS
    '최초 준비 시 접수에서 복사한 수집 목적. 후속 시도도 같은 목적을 유지한다.';

-- 동일 요청 키 복원과 재시도에서 처음 승인한 수집 목적을 바꾸지 못하게 한다.
CREATE FUNCTION preserve_nara_range_collection_profile() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.collection_profile IS DISTINCT FROM OLD.collection_profile THEN
        RAISE EXCEPTION 'range collection profile is immutable' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_nara_range_request_profile BEFORE UPDATE ON nara_range_collection_requests
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_collection_profile();
CREATE TRIGGER trg_nara_range_attempt_profile BEFORE UPDATE ON nara_range_collection_attempts
    FOR EACH ROW EXECUTE FUNCTION preserve_nara_range_collection_profile();
