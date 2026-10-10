-- 한 FULL 실행의 불변 조건과 마지막 검산/관계 게시 결과만 저장한다.
-- 페이지별 상태·retry·attempt는 기존 공통 Job만 소유한다.
CREATE TABLE industry_master_sync_runs (
    id BIGSERIAL PRIMARY KEY,
    producer_run_key VARCHAR(200) NOT NULL UNIQUE CHECK (length(trim(producer_run_key))>0),
    scope VARCHAR(20) NOT NULL CHECK (scope='FULL'),
    first_page_no INTEGER NOT NULL CHECK (first_page_no=1),
    num_of_rows INTEGER NOT NULL CHECK (num_of_rows BETWEEN 1 AND 999),
    source VARCHAR(30) NOT NULL CHECK (source='NARA'),
    operation VARCHAR(100) NOT NULL CHECK (operation='getIndstrytyBaseLawrgltInfoList'),
    request_params JSONB NOT NULL CHECK (request_params='{"type":"json"}'::jsonb),
    previous_applied_run_id BIGINT REFERENCES industry_master_sync_runs(id) ON DELETE RESTRICT,
    total_count INTEGER CHECK (total_count>=0),
    expected_page_count INTEGER CHECK (expected_page_count>=1),
    status VARCHAR(20) NOT NULL DEFAULT 'INCOMPLETE' CHECK (status IN ('INCOMPLETE','BLOCKED','APPLIED')),
    validation_revision BIGINT CHECK (validation_revision>=0),
    parser_contract_version VARCHAR(50),
    manifest_digest CHAR(64) CHECK (manifest_digest ~ '^[0-9a-f]{64}$'),
    final_unresolved_item_count INTEGER CHECK (final_unresolved_item_count>=0),
    final_deferred_relation_item_count INTEGER CHECK (final_deferred_relation_item_count>=0),
    resolved_name_count INTEGER CHECK (resolved_name_count>=0),
    added_relation_count INTEGER CHECK (added_relation_count>=0),
    updated_relation_count INTEGER CHECK (updated_relation_count>=0),
    deactivated_relation_count INTEGER CHECK (deactivated_relation_count>=0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    validated_at TIMESTAMPTZ,
    applied_at TIMESTAMPTZ,
    CHECK ((total_count IS NULL AND expected_page_count IS NULL) OR
        (total_count IS NOT NULL AND expected_page_count IS NOT NULL AND
            expected_page_count=GREATEST(1,(total_count::bigint+num_of_rows-1)/num_of_rows))),
    CHECK (previous_applied_run_id IS NULL OR previous_applied_run_id<>id),
    CHECK (status<>'INCOMPLETE' OR
        (validation_revision IS NULL AND parser_contract_version IS NULL AND manifest_digest IS NULL
         AND final_unresolved_item_count IS NULL AND final_deferred_relation_item_count IS NULL AND resolved_name_count IS NULL
         AND added_relation_count IS NULL AND updated_relation_count IS NULL AND deactivated_relation_count IS NULL
         AND validated_at IS NULL AND applied_at IS NULL)),
    CHECK (status='INCOMPLETE' OR
        (validation_revision IS NOT NULL AND parser_contract_version IS NOT NULL AND parser_contract_version='industry-master-v2'
         AND manifest_digest IS NOT NULL
         AND final_unresolved_item_count IS NOT NULL AND final_deferred_relation_item_count IS NOT NULL
         AND resolved_name_count IS NOT NULL AND validated_at IS NOT NULL)),
    CHECK (status<>'BLOCKED' OR
        (added_relation_count IS NULL AND updated_relation_count IS NULL AND deactivated_relation_count IS NULL AND applied_at IS NULL)),
    CHECK (status<>'APPLIED' OR
        (applied_at IS NOT NULL AND total_count IS NOT NULL AND total_count>0 AND final_unresolved_item_count=0
         AND final_deferred_relation_item_count=0 AND added_relation_count IS NOT NULL
         AND updated_relation_count IS NOT NULL AND deactivated_relation_count IS NOT NULL))
);
-- 같은 baseline에서 두 실행이 성공하지 못한다. 현재 회차는 APPLIED chain의 유일한 leaf다.
CREATE UNIQUE INDEX uq_industry_applied_successor ON industry_master_sync_runs(COALESCE(previous_applied_run_id,0))
    WHERE status='APPLIED';
CREATE INDEX idx_industry_applied_predecessor ON industry_master_sync_runs(previous_applied_run_id) WHERE status='APPLIED';

ALTER TABLE industry_source_payloads
    ADD COLUMN sync_run_id BIGINT REFERENCES industry_master_sync_runs(id) ON DELETE RESTRICT,
    ADD COLUMN page_no INTEGER CHECK (page_no>0),
    ADD COLUMN content_hash CHAR(64) CHECK (content_hash ~ '^[0-9a-f]{64}$'),
    ADD COLUMN published_processing_job_id BIGINT,
    ADD CONSTRAINT uq_industry_run_page UNIQUE(sync_run_id,page_no),
    ADD CONSTRAINT uq_industry_run_payload UNIQUE(sync_run_id,id),
    ADD CONSTRAINT fk_industry_published_job FOREIGN KEY(id,published_processing_job_id)
        REFERENCES industry_source_payload_job_links(source_payload_id,processing_job_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_industry_run_membership CHECK (
        (sync_run_id IS NULL AND page_no IS NULL AND published_processing_job_id IS NULL)
        OR (sync_run_id IS NOT NULL AND page_no IS NOT NULL AND content_hash IS NOT NULL)
    );

-- 기존 관계·공고 FK를 그대로 두고 새 행과 삭제의 검증 회차만 덧붙인다.
ALTER TABLE industry_inclusion_relations
    ADD COLUMN sync_run_id BIGINT REFERENCES industry_master_sync_runs(id) ON DELETE RESTRICT,
    ADD COLUMN deactivated_by_sync_run_id BIGINT REFERENCES industry_master_sync_runs(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_industry_relation_run_evidence FOREIGN KEY(sync_run_id,source_payload_id)
        REFERENCES industry_source_payloads(sync_run_id,id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_industry_relation_deactivation CHECK (deactivated_by_sync_run_id IS NULL OR deleted_at IS NOT NULL);

CREATE FUNCTION preserve_industry_sync_run() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'industry sync history is immutable' USING ERRCODE='55000'; END IF;
    IF NEW.previous_applied_run_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM industry_master_sync_runs WHERE id=NEW.previous_applied_run_id AND status='APPLIED'
    ) THEN RAISE EXCEPTION 'industry sync predecessor is not applied' USING ERRCODE='23514'; END IF;
    IF TG_OP='UPDATE' THEN
        IF OLD.status='APPLIED' OR
            (NEW.id,NEW.producer_run_key,NEW.scope,NEW.first_page_no,NEW.num_of_rows,NEW.source,NEW.operation,
             NEW.request_params,NEW.previous_applied_run_id,NEW.created_at) IS DISTINCT FROM
            (OLD.id,OLD.producer_run_key,OLD.scope,OLD.first_page_no,OLD.num_of_rows,OLD.source,OLD.operation,
             OLD.request_params,OLD.previous_applied_run_id,OLD.created_at)
            OR (OLD.total_count IS NOT NULL AND
                (NEW.total_count,NEW.expected_page_count) IS DISTINCT FROM (OLD.total_count,OLD.expected_page_count))
        THEN RAISE EXCEPTION 'industry sync contract is immutable' USING ERRCODE='55000'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_sync_run_history BEFORE INSERT OR UPDATE OR DELETE ON industry_master_sync_runs
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_sync_run();

CREATE FUNCTION preserve_industry_run_payload() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' THEN
        IF (NEW.id,NEW.sync_run_id,NEW.page_no,NEW.content_hash) IS DISTINCT FROM (OLD.id,OLD.sync_run_id,OLD.page_no,OLD.content_hash)
            OR (OLD.published_processing_job_id IS NOT NULL AND
                (NEW.published_processing_job_id,NEW.current_processing_job_id) IS DISTINCT FROM
                (OLD.published_processing_job_id,OLD.current_processing_job_id))
        THEN RAISE EXCEPTION 'industry page membership is immutable' USING ERRCODE='55000'; END IF;
    END IF;
    IF NEW.sync_run_id IS NOT NULL THEN
        IF NOT EXISTS (
            SELECT 1 FROM industry_master_sync_runs r WHERE r.id=NEW.sync_run_id AND r.total_count IS NOT NULL
                AND NEW.page_no BETWEEN 1 AND r.expected_page_count AND (TG_OP<>'INSERT' OR r.status<>'APPLIED')
        ) OR NOT EXISTS (
            SELECT 1 FROM nara_source_payload_processing_jobs j WHERE j.id=NEW.current_processing_job_id AND j.page_no=NEW.page_no
        ) THEN RAISE EXCEPTION 'invalid industry page membership' USING ERRCODE='23514'; END IF;
        IF NEW.published_processing_job_id IS NOT NULL AND NEW.published_processing_job_id<>NEW.current_processing_job_id
        THEN RAISE EXCEPTION 'industry publication must select current job' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_run_payload_history BEFORE INSERT OR UPDATE ON industry_source_payloads
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_run_payload();

-- run 게시와 모든 원문의 선택을 동일 commit에서 검산한다. 먼저 어느 쪽을 UPDATE해도 중간 상태는 외부에 보이지 않는다.
CREATE FUNCTION verify_industry_run_publication() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE run_id BIGINT; r industry_master_sync_runs%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME='industry_master_sync_runs' THEN run_id:=NEW.id; ELSE run_id:=NEW.sync_run_id; END IF;
    IF run_id IS NULL THEN RETURN NULL; END IF;
    SELECT * INTO r FROM industry_master_sync_runs WHERE id=run_id;
    IF r.status='APPLIED' THEN
        IF (SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=run_id)<>r.expected_page_count OR EXISTS (
            SELECT 1 FROM industry_source_payloads p JOIN nara_source_payload_processing_jobs j ON j.id=p.current_processing_job_id
            WHERE p.sync_run_id=run_id AND (p.published_processing_job_id IS NULL OR p.published_processing_job_id<>p.current_processing_job_id
                OR j.status NOT IN ('PROCESSED','PARTIALLY_PROCESSED'))
        ) THEN RAISE EXCEPTION 'industry applied pages are incomplete' USING ERRCODE='23514'; END IF;
    ELSIF EXISTS (SELECT 1 FROM industry_source_payloads WHERE sync_run_id=run_id AND published_processing_job_id IS NOT NULL) THEN
        RAISE EXCEPTION 'industry page has no applied publication' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_industry_run_publication AFTER INSERT OR UPDATE ON industry_master_sync_runs
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_run_publication();
CREATE CONSTRAINT TRIGGER trg_industry_page_publication AFTER INSERT OR UPDATE ON industry_source_payloads
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_run_publication();
