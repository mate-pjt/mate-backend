-- 전체/부분 게시가 같은 chain을 사용한다. 과거 원문·worker·v2 검산 값은 수정하지 않는다.
ALTER TABLE industry_master_sync_runs
    ADD COLUMN accepted_relation_pair_count INTEGER CHECK (accepted_relation_pair_count>=0);
ALTER TABLE industry_source_payload_item_failures
    ADD COLUMN validation_revision BIGINT CHECK (validation_revision>=0);
COMMENT ON COLUMN industry_master_sync_runs.accepted_relation_pair_count IS
    '최종 채택한 고유 방향 pair 수. 미검산과 과거 v2 이력은 null이며 실제 INSERT 수가 아니다.';
COMMENT ON COLUMN industry_source_payload_item_failures.validation_revision IS
    'null은 불변 worker 실패, nonnull은 원문 소속 회차의 완료 검산 revision이다.';

-- V128의 자동 생성 이름에 기대지 않고 status를 포함한 CHECK만 교체한다.
DO $$ DECLARE c RECORD; BEGIN
    FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='industry_master_sync_runs'::regclass
        AND contype='c' AND pg_get_constraintdef(oid) LIKE '%status%'
    LOOP EXECUTE format('ALTER TABLE industry_master_sync_runs DROP CONSTRAINT %I',c.conname); END LOOP;
    FOR c IN SELECT conname FROM pg_constraint WHERE conrelid='industry_source_payload_job_links'::regclass
        AND contype='c' AND pg_get_constraintdef(oid) LIKE '%parser_contract_version%'
    LOOP EXECUTE format('ALTER TABLE industry_source_payload_job_links DROP CONSTRAINT %I',c.conname); END LOOP;
END $$;
ALTER TABLE industry_master_sync_runs
    ADD CONSTRAINT chk_industry_sync_status CHECK (status IN ('INCOMPLETE','BLOCKED','APPLIED','PARTIALLY_APPLIED')),
    ADD CONSTRAINT chk_industry_sync_incomplete CHECK (status<>'INCOMPLETE' OR
        (validation_revision IS NULL AND parser_contract_version IS NULL AND manifest_digest IS NULL
         AND final_unresolved_item_count IS NULL AND final_deferred_relation_item_count IS NULL AND resolved_name_count IS NULL
         AND added_relation_count IS NULL AND updated_relation_count IS NULL AND deactivated_relation_count IS NULL
         AND accepted_relation_pair_count IS NULL AND validated_at IS NULL AND applied_at IS NULL)),
    ADD CONSTRAINT chk_industry_sync_validated CHECK (status='INCOMPLETE' OR
        (validation_revision IS NOT NULL AND parser_contract_version IS NOT NULL
         AND parser_contract_version IN ('industry-master-v2','industry-master-v3') AND manifest_digest IS NOT NULL
         AND final_unresolved_item_count IS NOT NULL AND final_deferred_relation_item_count IS NOT NULL
         AND resolved_name_count IS NOT NULL AND validated_at IS NOT NULL)),
    ADD CONSTRAINT chk_industry_sync_blocked CHECK (status<>'BLOCKED' OR
        (added_relation_count IS NULL AND updated_relation_count IS NULL AND deactivated_relation_count IS NULL AND applied_at IS NULL)),
    ADD CONSTRAINT chk_industry_sync_published CHECK (status NOT IN ('APPLIED','PARTIALLY_APPLIED') OR
        (applied_at IS NOT NULL AND total_count IS NOT NULL AND total_count>0 AND final_unresolved_item_count=0
         AND added_relation_count IS NOT NULL AND updated_relation_count IS NOT NULL AND deactivated_relation_count IS NOT NULL)),
    ADD CONSTRAINT chk_industry_sync_full CHECK (status<>'APPLIED' OR
        (final_deferred_relation_item_count=0 AND
            (parser_contract_version='industry-master-v2' OR accepted_relation_pair_count IS NOT NULL))),
    ADD CONSTRAINT chk_industry_sync_partial CHECK (status<>'PARTIALLY_APPLIED' OR
        (parser_contract_version='industry-master-v3' AND final_deferred_relation_item_count>0
         AND accepted_relation_pair_count IS NOT NULL AND accepted_relation_pair_count>0 AND deactivated_relation_count=0)),
    ADD CONSTRAINT chk_industry_sync_pair_counts CHECK (
        (parser_contract_version IS DISTINCT FROM 'industry-master-v2' OR accepted_relation_pair_count IS NULL)
        -- 차단 회차는 원천 총수 자체가 잘못될 수 있다. 실제 실패 item 수를 보존하고 게시에만 총수 상한을 적용한다.
        AND (status='BLOCKED' OR final_deferred_relation_item_count IS NULL
            OR total_count IS NULL OR final_deferred_relation_item_count<=total_count)
        AND (accepted_relation_pair_count IS NULL OR added_relation_count IS NULL
            OR added_relation_count::bigint+updated_relation_count<=accepted_relation_pair_count));
ALTER TABLE industry_source_payload_job_links ADD CONSTRAINT chk_industry_link_parser CHECK (
    (origin='LEGACY' AND parser_contract_version='legacy-unversioned' AND saved_master_item_count IS NULL)
    OR (origin<>'LEGACY' AND parser_contract_version IN ('industry-master-v2','industry-master-v3')));

DROP INDEX uq_industry_applied_successor;
DROP INDEX idx_industry_applied_predecessor;
CREATE UNIQUE INDEX uq_industry_applied_successor ON industry_master_sync_runs(COALESCE(previous_applied_run_id,0))
    WHERE status IN ('APPLIED','PARTIALLY_APPLIED');
CREATE INDEX idx_industry_applied_predecessor ON industry_master_sync_runs(previous_applied_run_id)
    WHERE status IN ('APPLIED','PARTIALLY_APPLIED');
DROP INDEX uq_industry_item_failure;
DROP INDEX idx_industry_failure_cursor;
CREATE UNIQUE INDEX uq_industry_item_failure ON industry_source_payload_item_failures
    (processing_job_id,COALESCE(validation_revision,-1),item_index,scope,COALESCE(group_index,0),error_code,COALESCE(error_field,''));
CREATE INDEX idx_industry_failure_cursor ON industry_source_payload_item_failures(processing_job_id,validation_revision,id);

-- revision은 모든 시도 이력으로 계산된다. 게시 후 current를 바꾸지 않는 새 link도 금지해야 번호가 고정된다.
CREATE FUNCTION prevent_industry_published_attempt() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    -- 기존 reprocess와 같이 원문 선택을 잠가 게시와 새 이력의 경쟁을 직렬화한다. run 역순 잠금은 없다.
    PERFORM 1 FROM industry_source_payloads WHERE id=NEW.source_payload_id FOR UPDATE;
    IF EXISTS (SELECT 1 FROM industry_source_payloads p JOIN industry_master_sync_runs r ON r.id=p.sync_run_id
        WHERE p.id=NEW.source_payload_id AND (p.published_processing_job_id IS NOT NULL OR r.status IN ('APPLIED','PARTIALLY_APPLIED')))
    THEN RAISE EXCEPTION 'industry published attempts are immutable' USING ERRCODE='55000'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER trg_industry_published_attempt BEFORE INSERT ON industry_source_payload_job_links
    FOR EACH ROW EXECUTE FUNCTION prevent_industry_published_attempt();

CREATE OR REPLACE FUNCTION preserve_industry_sync_run() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' THEN RAISE EXCEPTION 'industry sync history is immutable' USING ERRCODE='55000'; END IF;
    IF NEW.previous_applied_run_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM industry_master_sync_runs WHERE id=NEW.previous_applied_run_id AND status IN ('APPLIED','PARTIALLY_APPLIED')
    ) THEN RAISE EXCEPTION 'industry sync predecessor is not applied' USING ERRCODE='23514'; END IF;
    IF TG_OP='UPDATE' THEN
        IF OLD.status IN ('APPLIED','PARTIALLY_APPLIED') OR
            (NEW.id,NEW.producer_run_key,NEW.scope,NEW.first_page_no,NEW.num_of_rows,NEW.source,NEW.operation,
             NEW.request_params,NEW.previous_applied_run_id,NEW.created_at) IS DISTINCT FROM
            (OLD.id,OLD.producer_run_key,OLD.scope,OLD.first_page_no,OLD.num_of_rows,OLD.source,OLD.operation,
             OLD.request_params,OLD.previous_applied_run_id,OLD.created_at)
            OR (OLD.total_count IS NOT NULL AND
                (NEW.total_count,NEW.expected_page_count) IS DISTINCT FROM (OLD.total_count,OLD.expected_page_count))
        THEN RAISE EXCEPTION 'industry sync contract is immutable' USING ERRCODE='55000'; END IF;
        -- 같은 v3 검산을 후속 transaction에서 다시 쓰거나 이전 버전/번호로 되돌리지 않는다.
        IF (OLD.validation_revision IS NOT NULL AND (NEW.validation_revision IS NULL OR NEW.validation_revision<OLD.validation_revision))
            OR (OLD.parser_contract_version='industry-master-v3' AND
                (NEW.parser_contract_version IS DISTINCT FROM 'industry-master-v3'
                 OR (NEW.validation_revision=OLD.validation_revision AND NEW IS DISTINCT FROM OLD)))
        THEN RAISE EXCEPTION 'industry validation is immutable' USING ERRCODE='55000'; END IF;
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION preserve_industry_run_payload() RETURNS TRIGGER LANGUAGE plpgsql AS $$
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
                AND NEW.page_no BETWEEN 1 AND r.expected_page_count
                AND (TG_OP<>'INSERT' OR r.status NOT IN ('APPLIED','PARTIALLY_APPLIED'))
        ) OR NOT EXISTS (
            SELECT 1 FROM nara_source_payload_processing_jobs j WHERE j.id=NEW.current_processing_job_id AND j.page_no=NEW.page_no
        ) THEN RAISE EXCEPTION 'invalid industry page membership' USING ERRCODE='23514'; END IF;
        IF NEW.published_processing_job_id IS NOT NULL AND NEW.published_processing_job_id<>NEW.current_processing_job_id
        THEN RAISE EXCEPTION 'industry publication must select current job' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION verify_industry_run_publication() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE run_id BIGINT; r industry_master_sync_runs%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME='industry_master_sync_runs' THEN run_id:=NEW.id; ELSE run_id:=NEW.sync_run_id; END IF;
    IF run_id IS NULL THEN RETURN NULL; END IF;
    SELECT * INTO r FROM industry_master_sync_runs WHERE id=run_id;
    IF r.status IN ('APPLIED','PARTIALLY_APPLIED') THEN
        IF (SELECT count(*) FROM industry_source_payloads WHERE sync_run_id=run_id)<>r.expected_page_count OR EXISTS (
            SELECT 1 FROM industry_source_payloads p JOIN nara_source_payload_processing_jobs j ON j.id=p.current_processing_job_id
            JOIN industry_source_payload_job_links l ON l.processing_job_id=j.id
            WHERE p.sync_run_id=run_id AND (p.published_processing_job_id IS NULL OR p.published_processing_job_id<>p.current_processing_job_id
                OR j.status NOT IN ('PROCESSED','PARTIALLY_PROCESSED')
                OR l.parser_contract_version NOT IN ('industry-master-v2','industry-master-v3'))
        ) THEN RAISE EXCEPTION 'industry applied pages are incomplete' USING ERRCODE='23514'; END IF;
    ELSIF EXISTS (SELECT 1 FROM industry_source_payloads WHERE sync_run_id=run_id AND published_processing_job_id IS NOT NULL) THEN
        RAISE EXCEPTION 'industry page has no applied publication' USING ERRCODE='23514';
    END IF;
    RETURN NULL;
END $$;

-- worker 당시 집계는 완료 검산에서 추가한 실패의 영향을 받지 않는다.
CREATE OR REPLACE FUNCTION verify_industry_job_link() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE job_id BIGINT; j nara_source_payload_processing_jobs%ROWTYPE; l industry_source_payload_job_links%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME='nara_source_payload_processing_jobs' THEN job_id:=NEW.id; ELSE job_id:=NEW.processing_job_id; END IF;
    SELECT * INTO j FROM nara_source_payload_processing_jobs WHERE id=job_id;
    SELECT * INTO l FROM industry_source_payload_job_links WHERE processing_job_id=job_id;
    IF j.payload_type='INDUSTRY_MASTER' OR l.processing_job_id IS NOT NULL THEN
        IF j.id IS NULL OR l.processing_job_id IS NULL OR j.payload_type<>'INDUSTRY_MASTER'
            OR j.collection_run_id IS NOT NULL OR j.collection_operation IS NOT NULL
            OR j.business_type IS NOT NULL OR j.query_type IS NOT NULL OR j.deleted_at IS NOT NULL
            OR (j.status='PARTIALLY_PROCESSED' AND j.succeeded_item_count=0
                AND COALESCE(l.saved_master_item_count,0)=0 AND COALESCE(l.skipped_stale_master_count,0)=0)
            OR (l.saved_master_item_count IS NOT NULL AND j.status NOT IN ('PROCESSED','PARTIALLY_PROCESSED','FAILED'))
            OR j.item_count<>(SELECT item_count FROM industry_source_payloads WHERE id=l.source_payload_id)
            OR (l.origin<>'LEGACY' AND j.status IN ('PROCESSED','PARTIALLY_PROCESSED') AND l.saved_master_item_count IS NULL)
            OR (l.saved_master_item_count IS NOT NULL AND (
                j.succeeded_item_count+j.failed_item_count<>j.item_count
                OR j.failed_item_count<>(SELECT count(DISTINCT item_index) FROM industry_source_payload_item_failures
                    WHERE processing_job_id=job_id AND validation_revision IS NULL)
                OR l.deferred_relation_item_count<>(SELECT count(DISTINCT item_index) FROM industry_source_payload_item_failures
                    WHERE processing_job_id=job_id AND validation_revision IS NULL AND scope='RELATION')
            ))
        THEN RAISE EXCEPTION 'invalid industry processing job link' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NULL;
END $$;

CREATE OR REPLACE FUNCTION preserve_industry_failure_history() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE p industry_source_payloads%ROWTYPE; j nara_source_payload_processing_jobs%ROWTYPE; r industry_master_sync_runs%ROWTYPE;
BEGIN
    IF TG_OP<>'INSERT' THEN RAISE EXCEPTION 'industry failure history is immutable' USING ERRCODE='55000'; END IF;
    -- Job→raw 순서로 선택 변경과 직렬화한다. run을 뒤늦게 잠그지 않아 finalizer의 run→Job 순서를 보존한다.
    SELECT * INTO j FROM nara_source_payload_processing_jobs WHERE id=NEW.processing_job_id FOR UPDATE;
    SELECT * INTO p FROM industry_source_payloads WHERE id=NEW.source_payload_id FOR UPDATE;
    IF p.id IS NULL OR j.id IS NULL OR p.current_processing_job_id<>j.id OR NEW.item_index>=p.item_count
    THEN RAISE EXCEPTION 'invalid industry failure evidence' USING ERRCODE='23514'; END IF;
    IF NEW.validation_revision IS NULL THEN
        IF j.status<>'PROCESSING' THEN RAISE EXCEPTION 'invalid industry worker failure' USING ERRCODE='23514'; END IF;
    ELSE
        SELECT * INTO r FROM industry_master_sync_runs WHERE id=p.sync_run_id;
        IF r.id IS NULL OR NEW.scope<>'RELATION' OR j.status NOT IN ('PROCESSED','PARTIALLY_PROCESSED','FAILED')
            OR (NEW.group_index IS NULL AND
                (NEW.error_code<>'INVALID_INCLUDED_LICENSE_RELATION' OR NEW.error_field IS DISTINCT FROM 'inclsnLcns'))
            OR p.published_processing_job_id IS NOT NULL OR r.status IN ('APPLIED','PARTIALLY_APPLIED')
            OR NOT (NEW.validation_revision>COALESCE(r.validation_revision,-1)
                OR (r.parser_contract_version='industry-master-v2' AND NEW.validation_revision=r.validation_revision))
        THEN RAISE EXCEPTION 'invalid industry validation failure' USING ERRCODE='23514'; END IF;
    END IF;
    RETURN NEW;
END $$;

-- 완료 실패와 검산 summary가 같은 commit에 저장되고 실제 선택 revision을 가리키는지 대조한다.
CREATE FUNCTION verify_industry_validation_evidence() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE run_id BIGINT; r industry_master_sync_runs%ROWTYPE; actual_revision NUMERIC; deferred_items BIGINT;
BEGIN
    IF TG_TABLE_NAME='industry_source_payload_item_failures' THEN
        IF NEW.validation_revision IS NULL THEN RETURN NULL; END IF;
        SELECT sync_run_id INTO run_id FROM industry_source_payloads
            WHERE id=NEW.source_payload_id AND current_processing_job_id=NEW.processing_job_id;
        SELECT * INTO r FROM industry_master_sync_runs WHERE id=run_id;
        IF r.id IS NULL OR r.parser_contract_version IS DISTINCT FROM 'industry-master-v3'
            OR r.validation_revision IS DISTINCT FROM NEW.validation_revision
        THEN RAISE EXCEPTION 'industry validation failure has no saved validation' USING ERRCODE='23514'; END IF;
    ELSE
        run_id:=NEW.id;
        SELECT * INTO r FROM industry_master_sync_runs WHERE id=run_id;
        IF r.parser_contract_version IS DISTINCT FROM 'industry-master-v3' THEN RETURN NULL; END IF;
    END IF;
    SELECT COALESCE(sum(1::numeric+4::numeric*j.processing_attempt_count+
        CASE j.status WHEN 'RECEIVED' THEN 0 WHEN 'PROCESSING' THEN 1 WHEN 'RETRY_WAIT' THEN 2 ELSE 3 END),0)
        INTO actual_revision FROM industry_source_payloads p
        JOIN industry_source_payload_job_links l ON l.source_payload_id=p.id
        JOIN nara_source_payload_processing_jobs j ON j.id=l.processing_job_id WHERE p.sync_run_id=run_id;
    SELECT count(DISTINCT (f.source_payload_id,f.item_index)) INTO deferred_items
        FROM industry_source_payload_item_failures f JOIN industry_source_payloads p ON p.id=f.source_payload_id
        WHERE p.sync_run_id=run_id AND f.validation_revision=r.validation_revision AND f.scope='RELATION';
    IF r.validation_revision<>actual_revision OR r.final_deferred_relation_item_count<>deferred_items OR EXISTS (
        SELECT 1 FROM industry_source_payload_item_failures f JOIN industry_source_payloads p ON p.id=f.source_payload_id
        WHERE p.sync_run_id=run_id AND f.validation_revision=r.validation_revision AND f.processing_job_id<>p.current_processing_job_id
    ) THEN RAISE EXCEPTION 'industry validation summary mismatch' USING ERRCODE='23514'; END IF;
    RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_industry_validation_failure AFTER INSERT ON industry_source_payload_item_failures
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_validation_evidence();
CREATE CONSTRAINT TRIGGER trg_industry_validation_summary AFTER INSERT OR UPDATE ON industry_master_sync_runs
    DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_industry_validation_evidence();
