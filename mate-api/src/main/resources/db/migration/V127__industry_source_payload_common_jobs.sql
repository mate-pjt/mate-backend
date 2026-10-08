-- 업종 원문은 불변 근거로 보존하고 실행 상태는 공통 Job으로 한 번만 이관한다.
-- 이 migration은 기존 writer를 정지·배수한 창에서 실행한다. 구/신 앱 rolling 혼용은 불가하다.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM industry_source_payloads
        WHERE NOT (
            (status = 'RECEIVED' AND processed_item_count = 0 AND failed_item_count = 0 AND processed_at IS NULL)
            OR (status = 'PROCESSED' AND item_count = processed_item_count AND failed_item_count = 0 AND processed_at IS NOT NULL)
            OR (status = 'FAILED' AND processed_item_count = 0 AND failed_item_count <= item_count AND processed_at IS NOT NULL)
        )
    ) OR EXISTS (
        SELECT 1 FROM industry_source_payloads r
        JOIN nara_source_payload_processing_jobs j ON j.request_key = 'industry-master:legacy:' || r.id
    ) THEN
        RAISE EXCEPTION 'industry legacy processing history cannot be migrated' USING ERRCODE = '23514';
    END IF;
END $$;

ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_type CHECK (payload_type IN (
        'PARTICIPATION_REGION','BID_NOTICE_LIST','LICENSE_LIMIT','BASE_AMOUNT','PURCHASE_ITEM','BID_RESULT','INDUSTRY_MASTER'
    )),
    DROP CONSTRAINT chk_nara_source_payload_jobs_partial_counts,
    ADD CONSTRAINT chk_nara_source_payload_jobs_partial_counts CHECK (
        status <> 'PARTIALLY_PROCESSED'
        OR (payload_type IN ('PURCHASE_ITEM','INDUSTRY_MASTER') AND failed_item_count > 0)
        OR (payload_type NOT IN ('PURCHASE_ITEM','INDUSTRY_MASTER') AND succeeded_item_count > 0 AND failed_item_count > 0)
    ),
    ADD CONSTRAINT chk_industry_job_unbound CHECK (
        payload_type <> 'INDUSTRY_MASTER'
        OR (collection_run_id IS NULL AND collection_operation IS NULL AND business_type IS NULL AND query_type IS NULL)
    );

-- 연결은 실행 이력·파서 버전·업종 저장 성과만 소유한다. 상태/token/retry/count를 복제하지 않는다.
CREATE TABLE industry_source_payload_job_links (
    processing_job_id BIGINT PRIMARY KEY REFERENCES nara_source_payload_processing_jobs(id) ON DELETE RESTRICT,
    source_payload_id BIGINT NOT NULL REFERENCES industry_source_payloads(id) ON DELETE RESTRICT,
    prior_processing_job_id BIGINT,
    origin VARCHAR(20) NOT NULL CHECK (origin IN ('INITIAL','REPROCESS','LEGACY')),
    reprocess_key UUID,
    parser_contract_version VARCHAR(50) NOT NULL,
    saved_master_item_count INTEGER CHECK (saved_master_item_count >= 0),
    deferred_relation_item_count INTEGER CHECK (deferred_relation_item_count >= 0),
    inserted_master_count INTEGER CHECK (inserted_master_count >= 0),
    updated_master_count INTEGER CHECK (updated_master_count >= 0),
    skipped_deleted_master_count INTEGER CHECK (skipped_deleted_master_count >= 0),
    skipped_stale_master_count INTEGER CHECK (skipped_stale_master_count >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    UNIQUE (source_payload_id, processing_job_id),
    UNIQUE (source_payload_id, reprocess_key),
    FOREIGN KEY (source_payload_id, prior_processing_job_id)
        REFERENCES industry_source_payload_job_links(source_payload_id, processing_job_id) ON DELETE RESTRICT,
    CHECK (
        (origin = 'REPROCESS' AND prior_processing_job_id IS NOT NULL AND reprocess_key IS NOT NULL AND prior_processing_job_id <> processing_job_id)
        OR (origin IN ('INITIAL','LEGACY') AND prior_processing_job_id IS NULL AND reprocess_key IS NULL)
    ),
    CHECK (
        (origin = 'LEGACY' AND parser_contract_version = 'legacy-unversioned' AND saved_master_item_count IS NULL)
        OR (origin <> 'LEGACY' AND parser_contract_version = 'industry-master-v2')
    ),
    CHECK (
        (saved_master_item_count IS NULL AND deferred_relation_item_count IS NULL AND inserted_master_count IS NULL
            AND updated_master_count IS NULL AND skipped_deleted_master_count IS NULL AND skipped_stale_master_count IS NULL)
        OR (saved_master_item_count IS NOT NULL AND deferred_relation_item_count IS NOT NULL AND inserted_master_count IS NOT NULL
            AND updated_master_count IS NOT NULL AND skipped_deleted_master_count IS NOT NULL AND skipped_stale_master_count IS NOT NULL
            AND saved_master_item_count = inserted_master_count + updated_master_count)
    )
);
CREATE UNIQUE INDEX uq_industry_initial_link ON industry_source_payload_job_links(source_payload_id) WHERE origin IN ('INITIAL','LEGACY');
CREATE UNIQUE INDEX uq_industry_reprocess_successor ON industry_source_payload_job_links(prior_processing_job_id) WHERE origin = 'REPROCESS';

-- 실패는 원문 위치와 고정 분류만 보존한다. 자유문이나 원문 문자열은 복사하지 않는다.
CREATE TABLE industry_source_payload_item_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    processing_job_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL CHECK (item_index >= 0),
    group_index INTEGER CHECK (group_index > 0),
    scope VARCHAR(20) NOT NULL CHECK (scope IN ('ITEM','RELATION')),
    error_code VARCHAR(80) NOT NULL,
    error_field VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL,
    FOREIGN KEY (source_payload_id, processing_job_id)
        REFERENCES industry_source_payload_job_links(source_payload_id, processing_job_id) ON DELETE RESTRICT
);
CREATE UNIQUE INDEX uq_industry_item_failure ON industry_source_payload_item_failures
    (processing_job_id,item_index,scope,COALESCE(group_index,0),error_code,COALESCE(error_field,''));
CREATE INDEX idx_industry_failure_cursor ON industry_source_payload_item_failures(processing_job_id,id);

ALTER TABLE industry_source_payloads ADD COLUMN current_processing_job_id BIGINT;

INSERT INTO nara_source_payload_processing_jobs (
    payload_type,request_key,status,item_count,succeeded_item_count,failed_item_count,excluded_item_count,
    processing_attempt_count,processed_at,error_message,created_at,updated_at
)
SELECT 'INDUSTRY_MASTER','industry-master:legacy:' || id,status,item_count,processed_item_count,failed_item_count,0,
    CASE WHEN status = 'RECEIVED' THEN 0 ELSE 1 END,processed_at,error_message,created_at,updated_at
FROM industry_source_payloads;

INSERT INTO industry_source_payload_job_links (processing_job_id,source_payload_id,origin,parser_contract_version,created_at)
SELECT j.id,r.id,'LEGACY','legacy-unversioned',r.created_at FROM industry_source_payloads r
JOIN nara_source_payload_processing_jobs j ON j.request_key = 'industry-master:legacy:' || r.id;

UPDATE industry_source_payloads r SET current_processing_job_id = l.processing_job_id
FROM industry_source_payload_job_links l WHERE l.source_payload_id = r.id;

-- requestedCount는 당시 처리 대상 수다. 실제 inserted/updated 성과는 null로 남기고 추정하지 않는다.
DO $$
BEGIN
    IF (SELECT COUNT(*) FROM industry_source_payloads) <>
       (SELECT COUNT(*) FROM industry_source_payload_job_links WHERE origin = 'LEGACY')
    OR EXISTS (
        SELECT 1 FROM industry_source_payloads r LEFT JOIN nara_source_payload_processing_jobs j ON j.id = r.current_processing_job_id
        WHERE j.id IS NULL OR j.payload_type <> 'INDUSTRY_MASTER'
            OR j.status <> r.status OR j.item_count <> r.item_count
            OR j.succeeded_item_count <> r.processed_item_count OR j.failed_item_count <> r.failed_item_count
            OR j.processed_at IS DISTINCT FROM r.processed_at OR j.error_message IS DISTINCT FROM r.error_message
            OR j.created_at <> r.created_at OR j.updated_at <> r.updated_at
    ) THEN
        RAISE EXCEPTION 'industry legacy processing migration mismatch' USING ERRCODE = '23514';
    END IF;
END $$;
ALTER TABLE industry_source_payloads
    ALTER COLUMN current_processing_job_id SET NOT NULL,
    ADD CONSTRAINT fk_industry_current_job FOREIGN KEY (id,current_processing_job_id)
        REFERENCES industry_source_payload_job_links(source_payload_id,processing_job_id)
        ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
    DROP COLUMN status, DROP COLUMN processed_at, DROP COLUMN processed_item_count,
    DROP COLUMN failed_item_count, DROP COLUMN error_message;

-- 원래 수집 시각과 원문 ID가 마스터 최신성의 기준이다. 기존 행은 updated_at을 보수적 baseline으로 고정한다.
ALTER TABLE industries
    ADD COLUMN last_source_payload_id BIGINT REFERENCES industry_source_payloads(id) ON DELETE RESTRICT,
    ADD COLUMN source_fetched_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_industry_source_time CHECK (last_source_payload_id IS NULL OR source_fetched_at IS NOT NULL);
UPDATE industries SET source_fetched_at = updated_at;

CREATE FUNCTION verify_industry_job_link() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE job_id BIGINT; j nara_source_payload_processing_jobs%ROWTYPE; l industry_source_payload_job_links%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME = 'nara_source_payload_processing_jobs' THEN
        job_id := NEW.id;
    ELSE
        job_id := NEW.processing_job_id;
    END IF;
    SELECT * INTO j FROM nara_source_payload_processing_jobs WHERE id = job_id;
    SELECT * INTO l FROM industry_source_payload_job_links WHERE processing_job_id = job_id;
    IF j.payload_type = 'INDUSTRY_MASTER' OR l.processing_job_id IS NOT NULL THEN
        IF j.id IS NULL OR l.processing_job_id IS NULL OR j.payload_type <> 'INDUSTRY_MASTER'
            OR j.collection_run_id IS NOT NULL OR j.collection_operation IS NOT NULL
            OR j.business_type IS NOT NULL OR j.query_type IS NOT NULL OR j.deleted_at IS NOT NULL
            OR (j.status = 'PARTIALLY_PROCESSED' AND j.succeeded_item_count = 0 AND COALESCE(l.saved_master_item_count,0) = 0)
            OR (l.saved_master_item_count IS NOT NULL AND j.status NOT IN ('PROCESSED','PARTIALLY_PROCESSED','FAILED'))
            OR j.item_count <> (SELECT item_count FROM industry_source_payloads WHERE id=l.source_payload_id)
            OR (l.origin <> 'LEGACY' AND j.status IN ('PROCESSED','PARTIALLY_PROCESSED') AND l.saved_master_item_count IS NULL)
            OR (l.saved_master_item_count IS NOT NULL AND (
                j.succeeded_item_count + j.failed_item_count <> j.item_count
                OR j.failed_item_count <> (SELECT COUNT(DISTINCT item_index) FROM industry_source_payload_item_failures WHERE processing_job_id=job_id)
                OR l.deferred_relation_item_count <> (SELECT COUNT(DISTINCT item_index) FROM industry_source_payload_item_failures WHERE processing_job_id=job_id AND scope='RELATION')
            ))
        THEN RAISE EXCEPTION 'invalid industry processing job link' USING ERRCODE = '23514'; END IF;
    END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_industry_job_link AFTER INSERT OR UPDATE ON industry_source_payload_job_links
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_job_link();
CREATE CONSTRAINT TRIGGER trg_industry_job_type AFTER INSERT OR UPDATE ON nara_source_payload_processing_jobs
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_job_link();

CREATE FUNCTION preserve_industry_payload_history() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'industry payload history is immutable' USING ERRCODE = '55000'; END IF;
    IF (NEW.source,NEW.operation,NEW.request_key,NEW.request_params,NEW.payload_json,NEW.fetched_at,NEW.item_count,NEW.created_at)
        IS DISTINCT FROM (OLD.source,OLD.operation,OLD.request_key,OLD.request_params,OLD.payload_json,OLD.fetched_at,OLD.item_count,OLD.created_at)
    THEN RAISE EXCEPTION 'industry payload evidence is immutable' USING ERRCODE = '55000'; END IF;
    IF NEW.current_processing_job_id <> OLD.current_processing_job_id AND NOT EXISTS (
        SELECT 1 FROM industry_source_payload_job_links l
        JOIN nara_source_payload_processing_jobs j ON j.id = OLD.current_processing_job_id
        WHERE l.processing_job_id = NEW.current_processing_job_id AND l.source_payload_id = OLD.id
            AND l.origin = 'REPROCESS' AND l.prior_processing_job_id = OLD.current_processing_job_id
            AND j.status IN ('FAILED','PARTIALLY_PROCESSED')
    ) THEN RAISE EXCEPTION 'invalid industry current attempt transition' USING ERRCODE = '23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_payload_history BEFORE UPDATE OR DELETE ON industry_source_payloads
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_payload_history();

CREATE FUNCTION preserve_industry_link_history() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN RAISE EXCEPTION 'industry attempt history is immutable' USING ERRCODE = '55000'; END IF;
    IF (NEW.processing_job_id,NEW.source_payload_id,NEW.prior_processing_job_id,NEW.origin,NEW.reprocess_key,NEW.parser_contract_version,NEW.created_at)
        IS DISTINCT FROM (OLD.processing_job_id,OLD.source_payload_id,OLD.prior_processing_job_id,OLD.origin,OLD.reprocess_key,OLD.parser_contract_version,OLD.created_at)
        OR OLD.saved_master_item_count IS NOT NULL
    THEN RAISE EXCEPTION 'industry attempt evidence is immutable' USING ERRCODE = '55000'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_link_history BEFORE UPDATE OR DELETE ON industry_source_payload_job_links
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_link_history();

-- worker가 처리 중일 때만 실제 항목 위치를 추가하며 종료된 오류 이력은 덮거나 삭제하지 않는다.
CREATE FUNCTION preserve_industry_failure_history() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'industry failure history is immutable' USING ERRCODE = '55000';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM industry_source_payloads r JOIN nara_source_payload_processing_jobs j ON j.id=r.current_processing_job_id
        WHERE r.id=NEW.source_payload_id AND j.id=NEW.processing_job_id AND j.status='PROCESSING' AND NEW.item_index<r.item_count
    ) THEN RAISE EXCEPTION 'invalid industry failure evidence' USING ERRCODE = '23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_failure_history BEFORE INSERT OR UPDATE OR DELETE ON industry_source_payload_item_failures
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_failure_history();

CREATE FUNCTION preserve_industry_terminal_job() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.payload_type = 'INDUSTRY_MASTER' THEN
        IF TG_OP = 'DELETE' OR OLD.status IN ('PROCESSED','PARTIALLY_PROCESSED','FAILED')
            OR NEW.payload_type <> OLD.payload_type OR NEW.request_key <> OLD.request_key
        THEN RAISE EXCEPTION 'industry terminal job history is immutable' USING ERRCODE = '55000'; END IF;
    END IF;
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_terminal_job BEFORE UPDATE OR DELETE ON nara_source_payload_processing_jobs
    FOR EACH ROW EXECUTE FUNCTION preserve_industry_terminal_job();

CREATE FUNCTION verify_industry_master_source() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.last_source_payload_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM industry_source_payloads WHERE id = NEW.last_source_payload_id AND fetched_at = NEW.source_fetched_at
    ) THEN RAISE EXCEPTION 'industry source time mismatch' USING ERRCODE = '23514'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_master_source BEFORE INSERT OR UPDATE ON industries
    FOR EACH ROW EXECUTE FUNCTION verify_industry_master_source();
