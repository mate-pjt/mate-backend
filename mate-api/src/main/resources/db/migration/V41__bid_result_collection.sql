-- MAT-67 개찰·낙찰 결과 수집의 공통 Job, 실행 snapshot, 원문과 현재 projection 계약.
ALTER TABLE nara_collection_run_operations
    DROP CONSTRAINT chk_nara_collection_run_operations_operation,
    ADD CONSTRAINT chk_nara_collection_run_operations_operation
        CHECK (operation IN (
            'BID_NOTICE_LIST',
            'LICENSE_LIMIT',
            'PARTICIPATION_REGION',
            'BASE_AMOUNT',
            'PURCHASE_ITEM',
            'BID_RESULT'
        ));

ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_type
        CHECK (payload_type IN (
            'PARTICIPATION_REGION',
            'BID_NOTICE_LIST',
            'LICENSE_LIMIT',
            'BASE_AMOUNT',
            'PURCHASE_ITEM',
            'BID_RESULT'
        )),
    DROP CONSTRAINT chk_nara_source_payload_jobs_collection_operation,
    ADD CONSTRAINT chk_nara_source_payload_jobs_collection_operation
        CHECK (
            collection_operation IS NULL
            OR collection_operation IN (
                'BID_NOTICE_LIST',
                'LICENSE_LIMIT',
                'PARTICIPATION_REGION',
                'BASE_AMOUNT',
                'PURCHASE_ITEM',
                'BID_RESULT'
            )
        ),
    DROP CONSTRAINT chk_nara_source_payload_jobs_query_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_query_type
        CHECK (
            (
                payload_type = 'BID_NOTICE_LIST'
                AND query_type IS NOT NULL
                AND query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO', 'CHANGED_AT')
            )
            OR (
                payload_type = 'PURCHASE_ITEM'
                AND query_type IS NOT NULL
                AND query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO')
            )
            OR (payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM') AND query_type IS NULL)
        ),
    DROP CONSTRAINT chk_nara_source_payload_jobs_business_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_business_type
        CHECK (
            (
                payload_type = 'BID_NOTICE_LIST'
                AND business_type IS NOT NULL
                AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
            )
            OR (
                payload_type = 'PURCHASE_ITEM'
                AND business_type IS NOT NULL
                AND business_type IN ('GOODS', 'SERVICE')
            )
            OR (payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM') AND business_type IS NULL)
        ),
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_operation_pair,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_operation_pair
        CHECK (
            (payload_type = 'PURCHASE_ITEM' AND collection_operation IS NOT DISTINCT FROM 'PURCHASE_ITEM')
            OR (payload_type = 'BID_RESULT' AND collection_operation IS NOT DISTINCT FROM 'BID_RESULT')
            OR (
                payload_type NOT IN ('PURCHASE_ITEM', 'BID_RESULT')
                AND collection_operation IS DISTINCT FROM 'PURCHASE_ITEM'
                AND collection_operation IS DISTINCT FROM 'BID_RESULT'
            )
        );

-- BID_RESULT의 페이지 identity는 source operation과 target까지 포함해야 하므로 전용 원문 제약이 담당한다.
DROP INDEX uq_nara_source_payload_jobs_other_page;
CREATE UNIQUE INDEX uq_nara_source_payload_jobs_other_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, page_no)
    WHERE collection_run_id IS NOT NULL
      AND page_no IS NOT NULL
      AND deleted_at IS NULL
      AND payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM', 'BID_RESULT');

CREATE TABLE bid_notice_results (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    bid_clsfc_no VARCHAR(50) NOT NULL,
    rbid_no VARCHAR(50) NOT NULL,
    result_status VARCHAR(30) NOT NULL,
    planned_open_at TIMESTAMPTZ,
    actual_open_at TIMESTAMPTZ,
    participant_count INTEGER,
    opening_result_message VARCHAR(4000),
    winner_name VARCHAR(500),
    winner_business_no VARCHAR(20),
    winner_ceo_name VARCHAR(200),
    winner_address VARCHAR(1000),
    winner_phone VARCHAR(100),
    successful_bid_amount NUMERIC(24, 2),
    successful_bid_rate NUMERIC(18, 8),
    successful_bid_date DATE,
    successful_bid_officer VARCHAR(200),
    failing_reason VARCHAR(2000),
    rebid_reason VARCHAR(2000),
    rebid_deadline_at TIMESTAMPTZ,
    rebid_open_at TIMESTAMPTZ,
    planned_price NUMERIC(24, 2),
    base_amount NUMERIC(24, 2),
    declared_reserve_price_count INTEGER,
    winner_selection_basis VARCHAR(2000),
    reserve_price_opened_at TIMESTAMPTZ,
    base_amount_upper_count INTEGER,
    planned_price_pure_construction_cost NUMERIC(24, 2),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_result_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT chk_bn_result_clsfc_not_blank CHECK (btrim(bid_clsfc_no) <> ''),
    CONSTRAINT chk_bn_result_rbid_not_blank CHECK (btrim(rbid_no) <> ''),
    CONSTRAINT chk_bn_result_rbid_format CHECK (rbid_no ~ '^[0-9]{3}$'),
    CONSTRAINT chk_bn_result_status CHECK (result_status IN (
        'NOT_PUBLISHED', 'OPENED', 'AWARD_PENDING', 'AWARDED', 'UNSUCCESSFUL', 'REBID'
    )),
    CONSTRAINT chk_bn_result_participant_count CHECK (participant_count IS NULL OR participant_count >= 0),
    CONSTRAINT chk_bn_result_amount CHECK (successful_bid_amount IS NULL OR successful_bid_amount >= 0),
    CONSTRAINT chk_bn_result_reserve_count CHECK (
        declared_reserve_price_count IS NULL OR declared_reserve_price_count BETWEEN 1 AND 15
    ),
    CONSTRAINT chk_bn_result_upper_count CHECK (base_amount_upper_count IS NULL OR base_amount_upper_count >= 0)
);

ALTER TABLE bid_notice_results
    ADD CONSTRAINT uq_bn_result_id_notice UNIQUE (id, bid_notice_id);

CREATE UNIQUE INDEX uq_bn_result_active_key
    ON bid_notice_results(bid_notice_id, bid_clsfc_no, rbid_no)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_bn_result_notice
    ON bid_notice_results(bid_notice_id, id)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_result_collection_targets (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    target_stage VARCHAR(20) NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_result_id BIGINT,
    business_type VARCHAR(20) NOT NULL,
    recheck_phase VARCHAR(30),
    selected_next_check_at TIMESTAMPTZ,
    selected_base_open_at TIMESTAMPTZ,
    direct_request_key VARCHAR(250) NOT NULL,
    expected_payload_count INTEGER,
    outcome VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    external_failure_event_id BIGINT,
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_target_request_key UNIQUE (direct_request_key),
    CONSTRAINT uq_bn_result_target_id_context UNIQUE (
        id, collection_run_id, source_operation, business_type
    ),
    CONSTRAINT uq_bn_result_target_id_operation UNIQUE (id, source_operation),
    CONSTRAINT uq_bn_result_target_id_request UNIQUE (id, direct_request_key),
    CONSTRAINT uq_bn_result_target_id_notice UNIQUE (id, bid_notice_id),
    CONSTRAINT uq_bn_result_target_reservation_context UNIQUE (
        id, collection_run_id, bid_notice_id, target_stage, recheck_phase
    ),
    CONSTRAINT fk_bn_result_target_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_result_target_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_result_target_result_notice
        FOREIGN KEY (bid_result_id, bid_notice_id) REFERENCES bid_notice_results(id, bid_notice_id),
    CONSTRAINT chk_bn_result_target_operation_route CHECK (
        (
            target_stage = 'SUMMARY'
            AND source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_THNG',
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
                'GET_OPENG_RESULT_LIST_INFO_SERVC'
            )
            AND bid_result_id IS NULL
        )
        OR (
            target_stage = 'DETAIL'
            AND source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT',
                'GET_OPENG_RESULT_LIST_INFO_FAILING',
                'GET_OPENG_RESULT_LIST_INFO_REBID'
            )
            AND bid_result_id IS NOT NULL
        )
        OR (
            target_stage = 'DETAIL'
            AND source_operation IN (
                'GET_SCSBID_LIST_STTUS_THNG',
                'GET_SCSBID_LIST_STTUS_CNSTWK',
                'GET_SCSBID_LIST_STTUS_SERVC',
                'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL',
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL',
                'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
            )
            AND bid_result_id IS NULL
        )
    ),
    CONSTRAINT chk_bn_result_target_operation_business CHECK (
        (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_THNG',
                'GET_SCSBID_LIST_STTUS_THNG',
                'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL'
            )
            AND business_type = 'GOODS'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
                'GET_SCSBID_LIST_STTUS_CNSTWK',
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL'
            )
            AND business_type = 'CONSTRUCTION'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_SERVC',
                'GET_SCSBID_LIST_STTUS_SERVC',
                'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
            )
            AND business_type = 'SERVICE'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT',
                'GET_OPENG_RESULT_LIST_INFO_FAILING',
                'GET_OPENG_RESULT_LIST_INFO_REBID'
            )
            AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
        )
    ),
    CONSTRAINT chk_bn_result_target_phase CHECK (recheck_phase IS NULL OR recheck_phase IN ('OPENING_RESULT', 'FINAL_AWARD')),
    CONSTRAINT chk_bn_result_summary_recheck_context CHECK (
        target_stage <> 'SUMMARY'
        OR (recheck_phase IS NOT NULL AND selected_next_check_at IS NOT NULL)
    ),
    CONSTRAINT chk_bn_result_target_expected CHECK (expected_payload_count IS NULL OR expected_payload_count > 0),
    CONSTRAINT chk_bn_result_target_outcome CHECK (outcome IN (
        'PENDING', 'SOURCE_RECEIVED', 'NO_DATA', 'EXTERNAL_FAILED', 'NOTICE_DELETED'
    )),
    CONSTRAINT chk_bn_result_target_resolution CHECK (
        (
            outcome = 'PENDING'
            AND resolved_at IS NULL
            AND external_failure_event_id IS NULL
        )
        OR (
            outcome IN ('SOURCE_RECEIVED', 'NO_DATA')
            AND expected_payload_count IS NOT NULL
            AND resolved_at IS NOT NULL
            AND external_failure_event_id IS NULL
        )
        OR (
            outcome = 'NOTICE_DELETED'
            AND resolved_at IS NOT NULL
            AND external_failure_event_id IS NULL
        )
        OR (
            outcome = 'EXTERNAL_FAILED'
            AND resolved_at IS NOT NULL
            AND external_failure_event_id IS NOT NULL
        )
    )
);

CREATE UNIQUE INDEX uq_bn_result_summary_target
    ON bid_notice_result_collection_targets(collection_run_id, source_operation, bid_notice_id)
    WHERE target_stage = 'SUMMARY';
CREATE UNIQUE INDEX uq_bn_result_detail_notice_target
    ON bid_notice_result_collection_targets(collection_run_id, source_operation, bid_notice_id)
    WHERE target_stage = 'DETAIL' AND bid_result_id IS NULL;
CREATE UNIQUE INDEX uq_bn_result_detail_result_target
    ON bid_notice_result_collection_targets(collection_run_id, source_operation, bid_result_id)
    WHERE target_stage = 'DETAIL' AND bid_result_id IS NOT NULL;
CREATE INDEX idx_bn_result_target_run_stage_outcome
    ON bid_notice_result_collection_targets(collection_run_id, target_stage, outcome, id);

-- notice-level target이 선정 당시 관측한 기존 result 집합이다. 정상 0건에서도 placeholder 없이 대상 source state를 확정한다.
CREATE TABLE bid_notice_result_collection_target_results (
    target_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_result_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (target_id, bid_result_id),
    CONSTRAINT fk_bn_result_target_result_target
        FOREIGN KEY (target_id, bid_notice_id)
        REFERENCES bid_notice_result_collection_targets(id, bid_notice_id),
    CONSTRAINT fk_bn_result_target_result_result
        FOREIGN KEY (bid_result_id, bid_notice_id)
        REFERENCES bid_notice_results(id, bid_notice_id)
);
CREATE INDEX idx_bn_result_target_result_result
    ON bid_notice_result_collection_target_results(bid_result_id, target_id);

-- target이 0건이어도 이 marker가 detail snapshot 확정을 명시한다.
CREATE TABLE bid_notice_result_detail_target_snapshots (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    collection_operation VARCHAR(50) NOT NULL,
    finalized_at TIMESTAMPTZ NOT NULL,
    selected_target_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_detail_snapshot_run_operation UNIQUE (collection_run_id, collection_operation),
    CONSTRAINT fk_bn_result_detail_snapshot_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_result_detail_snapshot_operation
        FOREIGN KEY (collection_run_id, collection_operation)
        REFERENCES nara_collection_run_operations(collection_run_id, operation),
    CONSTRAINT chk_bn_result_detail_snapshot_operation CHECK (collection_operation = 'BID_RESULT'),
    CONSTRAINT chk_bn_result_detail_snapshot_count CHECK (selected_target_count >= 0)
);

-- target이 0건인 정기 재확인 Run도 immutable snapshot으로 확정한다.
CREATE TABLE bid_notice_result_recheck_run_snapshots (
    collection_run_id BIGINT PRIMARY KEY,
    collection_operation VARCHAR(50) NOT NULL,
    requested_limit INTEGER NOT NULL,
    selected_target_count INTEGER NOT NULL,
    selected_recheck_state_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_result_recheck_snapshot_run
        FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_result_recheck_snapshot_operation
        FOREIGN KEY (collection_run_id, collection_operation)
        REFERENCES nara_collection_run_operations(collection_run_id, operation),
    CONSTRAINT chk_bn_result_recheck_snapshot_operation CHECK (collection_operation = 'BID_RESULT'),
    CONSTRAINT chk_bn_result_recheck_snapshot_limit CHECK (requested_limit BETWEEN 1 AND 100),
    CONSTRAINT chk_bn_result_recheck_snapshot_counts CHECK (
        selected_target_count >= 0
        AND selected_target_count <= requested_limit
        AND selected_recheck_state_count >= selected_target_count
    )
);

CREATE TABLE bid_notice_result_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    processing_job_id BIGINT NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    source VARCHAR(30) NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    request_scope VARCHAR(30) NOT NULL,
    business_type VARCHAR(20) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    collection_run_id BIGINT NOT NULL,
    collection_operation VARCHAR(50) NOT NULL,
    page_no INTEGER NOT NULL,
    collection_target_id BIGINT,
    target_page_count INTEGER,
    item_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bn_result_payload_job UNIQUE (processing_job_id),
    CONSTRAINT uq_bn_result_payload_request_key UNIQUE (request_key),
    CONSTRAINT uq_bn_result_payload_id_target UNIQUE (id, collection_target_id),
    CONSTRAINT uq_bn_result_payload_id_operation UNIQUE (id, source_operation),
    CONSTRAINT uq_bn_result_payload_discovery_context UNIQUE (id, collection_run_id, source_operation),
    CONSTRAINT uq_bn_result_payload_id_target_operation UNIQUE (id, collection_target_id, source_operation),
    CONSTRAINT fk_bn_result_payload_job FOREIGN KEY (processing_job_id) REFERENCES nara_source_payload_processing_jobs(id),
    CONSTRAINT fk_bn_result_payload_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_result_payload_target_context
        FOREIGN KEY (collection_target_id, collection_run_id, source_operation, business_type)
        REFERENCES bid_notice_result_collection_targets(id, collection_run_id, source_operation, business_type),
    CONSTRAINT chk_bn_result_payload_source CHECK (source = 'NARA'),
    CONSTRAINT chk_bn_result_payload_operation_business CHECK (
        (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_THNG',
                'GET_SCSBID_LIST_STTUS_THNG',
                'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL'
            )
            AND business_type = 'GOODS'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
                'GET_SCSBID_LIST_STTUS_CNSTWK',
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL'
            )
            AND business_type = 'CONSTRUCTION'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_SERVC',
                'GET_SCSBID_LIST_STTUS_SERVC',
                'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
            )
            AND business_type = 'SERVICE'
        )
        OR (
            source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT',
                'GET_OPENG_RESULT_LIST_INFO_FAILING',
                'GET_OPENG_RESULT_LIST_INFO_REBID'
            )
            AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE')
        )
    ),
    CONSTRAINT chk_bn_result_payload_operation CHECK (collection_operation = 'BID_RESULT'),
    CONSTRAINT chk_bn_result_payload_page CHECK (page_no > 0),
    CONSTRAINT chk_bn_result_payload_target_page_count CHECK (target_page_count IS NULL OR target_page_count > 0),
    CONSTRAINT chk_bn_result_payload_item_count CHECK (item_count >= 0),
    CONSTRAINT chk_bn_result_payload_request_context CHECK (
        (
            request_scope = 'WINDOW'
            AND source_operation IN (
                'GET_OPENG_RESULT_LIST_INFO_THNG',
                'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
                'GET_OPENG_RESULT_LIST_INFO_SERVC'
            )
            AND collection_target_id IS NULL
            AND target_page_count IS NULL
        )
        OR (
            request_scope = 'BID_NOTICE'
            AND collection_target_id IS NOT NULL
            AND target_page_count IS NOT NULL
            AND page_no <= target_page_count
        )
    )
);

CREATE UNIQUE INDEX uq_bn_result_payload_window_page
    ON bid_notice_result_source_payloads(collection_run_id, source_operation, business_type, page_no)
    WHERE request_scope = 'WINDOW' AND deleted_at IS NULL;
CREATE UNIQUE INDEX uq_bn_result_payload_target_page
    ON bid_notice_result_source_payloads(collection_target_id, page_no)
    WHERE request_scope = 'BID_NOTICE' AND deleted_at IS NULL;
CREATE INDEX idx_bn_result_payload_run
    ON bid_notice_result_source_payloads(collection_run_id, source_operation, page_no)
    WHERE deleted_at IS NULL;

-- 원문 JSON과 분리해 정상적으로 정규화된 page의 durable evidence를 보존한다.
-- malformed envelope는 이 테이블에 행을 만들 수 없고 공통 Job 실패 경로로만 확정한다.
CREATE TABLE bid_notice_result_source_payload_observations (
    source_payload_id BIGINT PRIMARY KEY,
    envelope_status VARCHAR(20) NOT NULL,
    reported_num_of_rows INTEGER NOT NULL,
    reported_total_count INTEGER NOT NULL,
    succeeded_item_count INTEGER NOT NULL,
    failed_item_count INTEGER NOT NULL,
    excluded_item_count INTEGER NOT NULL,
    normalized_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_result_observation_payload
        FOREIGN KEY (source_payload_id) REFERENCES bid_notice_result_source_payloads(id),
    CONSTRAINT chk_bn_result_observation_status CHECK (envelope_status IN ('HAS_ROWS', 'NO_ROWS')),
    CONSTRAINT chk_bn_result_observation_page_size CHECK (reported_num_of_rows > 0),
    CONSTRAINT chk_bn_result_observation_total_count CHECK (reported_total_count >= 0),
    CONSTRAINT chk_bn_result_observation_item_counts CHECK (
        succeeded_item_count >= 0
        AND failed_item_count >= 0
        AND excluded_item_count >= 0
    ),
    CONSTRAINT chk_bn_result_observation_lifecycle CHECK (
        (
            envelope_status = 'NO_ROWS'
            AND reported_total_count = 0
            AND succeeded_item_count = 0
            AND failed_item_count = 0
            AND excluded_item_count = 0
        )
        OR (
            envelope_status = 'HAS_ROWS'
            AND reported_total_count > 0
            AND succeeded_item_count + failed_item_count + excluded_item_count > 0
            AND succeeded_item_count + failed_item_count + excluded_item_count <= reported_total_count
        )
    )
);

-- projection 적용 여부와 별개로 이번 Run의 정상 summary item에서 발견한 result 실행을 보존한다.
CREATE TABLE bid_notice_result_summary_discoveries (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    source_item_index INTEGER NOT NULL,
    collection_run_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_result_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_summary_discovery_item UNIQUE (source_payload_id, source_item_index),
    CONSTRAINT fk_bn_result_summary_discovery_payload
        FOREIGN KEY (source_payload_id, collection_run_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_run_id, source_operation),
    CONSTRAINT fk_bn_result_summary_discovery_result
        FOREIGN KEY (bid_result_id, bid_notice_id)
        REFERENCES bid_notice_results(id, bid_notice_id),
    CONSTRAINT chk_bn_result_summary_discovery_item_index CHECK (source_item_index >= 0),
    CONSTRAINT chk_bn_result_summary_discovery_operation CHECK (source_operation IN (
        'GET_OPENG_RESULT_LIST_INFO_THNG',
        'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
        'GET_OPENG_RESULT_LIST_INFO_SERVC'
    ))
);
CREATE INDEX idx_bn_result_summary_discovery_run
    ON bid_notice_result_summary_discoveries(collection_run_id, bid_notice_id, bid_result_id);

CREATE TABLE bid_notice_result_target_payloads (
    target_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (target_id, source_payload_id),
    CONSTRAINT fk_bn_result_target_payload_target FOREIGN KEY (target_id) REFERENCES bid_notice_result_collection_targets(id),
    CONSTRAINT fk_bn_result_target_payload_source
        FOREIGN KEY (source_payload_id, target_id)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id)
);

CREATE TABLE bid_notice_result_collection_failure_events (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL,
    direct_request_key VARCHAR(250) NOT NULL,
    failed_page_no INTEGER NOT NULL,
    error_type VARCHAR(50) NOT NULL,
    error_code VARCHAR(100) NOT NULL,
    error_message VARCHAR(1000) NOT NULL,
    retryable BOOLEAN NOT NULL,
    failed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_collection_failure_target UNIQUE (target_id),
    CONSTRAINT uq_bn_result_collection_failure_request UNIQUE (direct_request_key),
    CONSTRAINT fk_bn_result_collection_failure_target
        FOREIGN KEY (target_id, direct_request_key)
        REFERENCES bid_notice_result_collection_targets(id, direct_request_key),
    CONSTRAINT chk_bn_result_collection_failure_text CHECK (
        btrim(error_type) <> '' AND btrim(error_code) <> '' AND btrim(error_message) <> ''
    ),
    CONSTRAINT chk_bn_result_collection_failure_page CHECK (failed_page_no > 0)
);

ALTER TABLE bid_notice_result_collection_targets
    ADD CONSTRAINT fk_bn_result_target_external_failure
        FOREIGN KEY (external_failure_event_id) REFERENCES bid_notice_result_collection_failure_events(id);

CREATE TABLE bid_notice_result_source_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    collection_target_id BIGINT,
    bid_notice_id BIGINT,
    bid_result_id BIGINT,
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_failure_payload_item UNIQUE (source_payload_id, item_index),
    CONSTRAINT fk_bn_result_failure_payload FOREIGN KEY (source_payload_id) REFERENCES bid_notice_result_source_payloads(id),
    CONSTRAINT fk_bn_result_failure_payload_target
        FOREIGN KEY (source_payload_id, collection_target_id)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id),
    CONSTRAINT fk_bn_result_failure_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_result_failure_target_notice
        FOREIGN KEY (collection_target_id, bid_notice_id)
        REFERENCES bid_notice_result_collection_targets(id, bid_notice_id),
    CONSTRAINT fk_bn_result_failure_result_notice
        FOREIGN KEY (bid_result_id, bid_notice_id) REFERENCES bid_notice_results(id, bid_notice_id),
    CONSTRAINT chk_bn_result_failure_item_index CHECK (item_index >= 0),
    CONSTRAINT chk_bn_result_failure_result_context CHECK (bid_result_id IS NULL OR bid_notice_id IS NOT NULL),
    CONSTRAINT chk_bn_result_failure_resolution CHECK (resolution_status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT chk_bn_result_failure_resolution_time CHECK (
        (resolution_status = 'OPEN' AND resolved_at IS NULL)
        OR (resolution_status = 'RESOLVED' AND resolved_at IS NOT NULL)
    )
);

CREATE TABLE bid_notice_result_participant_staging_rows (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    source_page_no INTEGER NOT NULL,
    source_item_index INTEGER NOT NULL,
    source_version_at TIMESTAMPTZ NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_clsfc_no VARCHAR(50) NOT NULL,
    rbid_no VARCHAR(50) NOT NULL,
    opening_rank VARCHAR(50),
    participant_business_no VARCHAR(20),
    participant_name VARCHAR(500),
    participant_ceo_name VARCHAR(200),
    bid_amount NUMERIC(24, 2),
    bid_rate NUMERIC(18, 8),
    bid_at TIMESTAMPTZ,
    result_remark VARCHAR(2000),
    draw_number_1 INTEGER,
    draw_number_2 INTEGER,
    bid_price_evaluation_value NUMERIC(24, 8),
    technical_nature_evaluation_value NUMERIC(24, 8),
    technical_evaluation_value NUMERIC(24, 8),
    total_evaluation_amount_value NUMERIC(24, 8),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_participant_staging_item UNIQUE (target_id, source_payload_id, source_item_index),
    CONSTRAINT fk_bn_result_participant_staging_target FOREIGN KEY (target_id) REFERENCES bid_notice_result_collection_targets(id),
    CONSTRAINT fk_bn_result_participant_staging_payload
        FOREIGN KEY (source_payload_id, target_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id, source_operation),
    CONSTRAINT fk_bn_result_participant_staging_notice
        FOREIGN KEY (target_id, bid_notice_id)
        REFERENCES bid_notice_result_collection_targets(id, bid_notice_id),
    CONSTRAINT chk_bn_result_participant_staging_page CHECK (source_page_no > 0),
    CONSTRAINT chk_bn_result_participant_staging_operation
        CHECK (source_operation = 'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT'),
    CONSTRAINT chk_bn_result_participant_staging_item_index CHECK (source_item_index >= 0),
    CONSTRAINT chk_bn_result_participant_staging_clsfc CHECK (btrim(bid_clsfc_no) <> ''),
    CONSTRAINT chk_bn_result_participant_staging_rbid CHECK (btrim(rbid_no) <> ''),
    CONSTRAINT chk_bn_result_participant_staging_rbid_format CHECK (rbid_no ~ '^[0-9]{3}$'),
    CONSTRAINT chk_bn_result_participant_staging_amount CHECK (bid_amount IS NULL OR bid_amount >= 0)
);

CREATE INDEX idx_bn_result_participant_staging_target
    ON bid_notice_result_participant_staging_rows(target_id, source_page_no, source_item_index, id);

CREATE TABLE bid_notice_result_reserve_price_staging_rows (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    source_page_no INTEGER NOT NULL,
    source_item_index INTEGER NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_clsfc_no VARCHAR(50) NOT NULL,
    rbid_no VARCHAR(50) NOT NULL,
    source_version_at TIMESTAMPTZ NOT NULL,
    sequence_no INTEGER NOT NULL,
    candidate_price NUMERIC(24, 2) NOT NULL,
    selected BOOLEAN,
    draw_count INTEGER,
    written_at TIMESTAMPTZ,
    planned_price NUMERIC(24, 2),
    base_amount NUMERIC(24, 2),
    declared_reserve_price_count INTEGER NOT NULL,
    winner_selection_basis VARCHAR(2000),
    reserve_price_opened_at TIMESTAMPTZ,
    base_amount_upper_count INTEGER,
    planned_price_pure_construction_cost NUMERIC(24, 2),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_reserve_staging_item UNIQUE (target_id, source_payload_id, source_item_index),
    CONSTRAINT fk_bn_result_reserve_staging_target FOREIGN KEY (target_id) REFERENCES bid_notice_result_collection_targets(id),
    CONSTRAINT fk_bn_result_reserve_staging_payload
        FOREIGN KEY (source_payload_id, target_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id, source_operation),
    CONSTRAINT fk_bn_result_reserve_staging_notice
        FOREIGN KEY (target_id, bid_notice_id)
        REFERENCES bid_notice_result_collection_targets(id, bid_notice_id),
    CONSTRAINT chk_bn_result_reserve_staging_page CHECK (source_page_no > 0),
    CONSTRAINT chk_bn_result_reserve_staging_operation CHECK (source_operation IN (
        'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
    )),
    CONSTRAINT chk_bn_result_reserve_staging_item_index CHECK (source_item_index >= 0),
    CONSTRAINT chk_bn_result_reserve_staging_clsfc CHECK (btrim(bid_clsfc_no) <> ''),
    CONSTRAINT chk_bn_result_reserve_staging_rbid CHECK (btrim(rbid_no) <> ''),
    CONSTRAINT chk_bn_result_reserve_staging_rbid_format CHECK (rbid_no ~ '^[0-9]{3}$'),
    CONSTRAINT chk_bn_result_reserve_staging_sequence CHECK (sequence_no BETWEEN 1 AND 15),
    CONSTRAINT chk_bn_result_reserve_staging_price CHECK (candidate_price >= 0),
    CONSTRAINT chk_bn_result_reserve_staging_draw_count CHECK (draw_count IS NULL OR draw_count >= 0),
    CONSTRAINT chk_bn_result_reserve_staging_declared_count
        CHECK (declared_reserve_price_count BETWEEN 1 AND 15),
    CONSTRAINT chk_bn_result_reserve_staging_upper_count
        CHECK (base_amount_upper_count IS NULL OR base_amount_upper_count >= 0),
    CONSTRAINT chk_bn_result_reserve_staging_common_amounts CHECK (
        (planned_price IS NULL OR planned_price >= 0)
        AND (base_amount IS NULL OR base_amount >= 0)
        AND (
            planned_price_pure_construction_cost IS NULL
            OR planned_price_pure_construction_cost >= 0
        )
    )
);

CREATE INDEX idx_bn_result_reserve_staging_target
    ON bid_notice_result_reserve_price_staging_rows(target_id, source_page_no, sequence_no, id);

CREATE TABLE bid_notice_result_participants (
    id BIGSERIAL PRIMARY KEY,
    bid_result_id BIGINT NOT NULL,
    opening_rank VARCHAR(50),
    participant_business_no VARCHAR(20),
    participant_name VARCHAR(500),
    participant_ceo_name VARCHAR(200),
    bid_amount NUMERIC(24, 2),
    bid_rate NUMERIC(18, 8),
    bid_at TIMESTAMPTZ,
    result_remark VARCHAR(2000),
    draw_number_1 INTEGER,
    draw_number_2 INTEGER,
    bid_price_evaluation_value NUMERIC(24, 8),
    technical_nature_evaluation_value NUMERIC(24, 8),
    technical_evaluation_value NUMERIC(24, 8),
    total_evaluation_amount_value NUMERIC(24, 8),
    source_row_order INTEGER NOT NULL,
    last_source_payload_id BIGINT NOT NULL,
    last_target_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_result_participant_result FOREIGN KEY (bid_result_id) REFERENCES bid_notice_results(id),
    CONSTRAINT fk_bn_result_participant_payload_target
        FOREIGN KEY (last_source_payload_id, last_target_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id, source_operation),
    CONSTRAINT chk_bn_result_participant_operation
        CHECK (source_operation = 'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT'),
    CONSTRAINT chk_bn_result_participant_order CHECK (source_row_order > 0),
    CONSTRAINT chk_bn_result_participant_amount CHECK (bid_amount IS NULL OR bid_amount >= 0)
);

CREATE UNIQUE INDEX uq_bn_result_participant_active_order
    ON bid_notice_result_participants(bid_result_id, source_row_order)
    WHERE deleted_at IS NULL;
CREATE INDEX idx_bn_result_participant_result
    ON bid_notice_result_participants(bid_result_id, source_row_order, id)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_result_reserve_prices (
    id BIGSERIAL PRIMARY KEY,
    bid_result_id BIGINT NOT NULL,
    sequence_no INTEGER NOT NULL,
    candidate_price NUMERIC(24, 2) NOT NULL,
    selected BOOLEAN,
    draw_count INTEGER,
    written_at TIMESTAMPTZ,
    last_source_payload_id BIGINT NOT NULL,
    last_target_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_result_reserve_result FOREIGN KEY (bid_result_id) REFERENCES bid_notice_results(id),
    CONSTRAINT fk_bn_result_reserve_payload_target
        FOREIGN KEY (last_source_payload_id, last_target_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id, source_operation),
    CONSTRAINT chk_bn_result_reserve_operation CHECK (source_operation IN (
        'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
    )),
    CONSTRAINT chk_bn_result_reserve_sequence CHECK (sequence_no BETWEEN 1 AND 15),
    CONSTRAINT chk_bn_result_reserve_price CHECK (candidate_price >= 0),
    CONSTRAINT chk_bn_result_reserve_draw_count CHECK (draw_count IS NULL OR draw_count >= 0)
);

CREATE UNIQUE INDEX uq_bn_result_reserve_active_sequence
    ON bid_notice_result_reserve_prices(bid_result_id, sequence_no)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_result_source_states (
    id BIGSERIAL PRIMARY KEY,
    bid_result_id BIGINT NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    observation_status VARCHAR(30) NOT NULL,
    source_version_at TIMESTAMPTZ,
    content_fingerprint VARCHAR(64),
    observed_at TIMESTAMPTZ NOT NULL,
    last_normal_observed_at TIMESTAMPTZ,
    source_payload_id BIGINT,
    collection_target_id BIGINT,
    error_code VARCHAR(100),
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_result_source_state_result FOREIGN KEY (bid_result_id) REFERENCES bid_notice_results(id),
    CONSTRAINT fk_bn_result_source_state_payload
        FOREIGN KEY (source_payload_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, source_operation),
    CONSTRAINT fk_bn_result_source_state_target
        FOREIGN KEY (collection_target_id, source_operation)
        REFERENCES bid_notice_result_collection_targets(id, source_operation),
    CONSTRAINT fk_bn_result_source_state_payload_target
        FOREIGN KEY (source_payload_id, collection_target_id, source_operation)
        REFERENCES bid_notice_result_source_payloads(id, collection_target_id, source_operation),
    CONSTRAINT chk_bn_result_source_state_operation CHECK (source_operation IN (
        'GET_OPENG_RESULT_LIST_INFO_THNG',
        'GET_OPENG_RESULT_LIST_INFO_CNSTWK',
        'GET_OPENG_RESULT_LIST_INFO_SERVC',
        'GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT',
        'GET_SCSBID_LIST_STTUS_THNG',
        'GET_SCSBID_LIST_STTUS_CNSTWK',
        'GET_SCSBID_LIST_STTUS_SERVC',
        'GET_OPENG_RESULT_LIST_INFO_FAILING',
        'GET_OPENG_RESULT_LIST_INFO_REBID',
        'GET_OPENG_RESULT_LIST_INFO_THNG_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_CNSTWK_PREPAR_PC_DETAIL',
        'GET_OPENG_RESULT_LIST_INFO_SERVC_PREPAR_PC_DETAIL'
    )),
    CONSTRAINT chk_bn_result_source_state_status CHECK (observation_status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED')),
    CONSTRAINT chk_bn_result_source_state_evidence CHECK (
        (
            observation_status IN ('HAS_ROWS', 'NO_ROWS')
            AND source_payload_id IS NOT NULL
            AND source_version_at IS NOT NULL
            AND content_fingerprint ~ '^[0-9a-f]{64}$'
            AND error_code IS NULL
            AND error_message IS NULL
        )
        OR (
            observation_status = 'FETCH_FAILED'
            AND collection_target_id IS NOT NULL
            AND source_version_at IS NULL
            AND content_fingerprint IS NULL
            AND error_code IS NOT NULL
            AND error_message IS NOT NULL
        )
    )
);

CREATE UNIQUE INDEX uq_bn_result_source_state_active
    ON bid_notice_result_source_states(bid_result_id, source_operation)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_result_recheck_states (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    bid_result_id BIGINT,
    phase VARCHAR(30) NOT NULL,
    recheck_status VARCHAR(30) NOT NULL,
    base_open_at TIMESTAMPTZ,
    next_check_at TIMESTAMPTZ,
    last_checked_at TIMESTAMPTZ,
    exhausted_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_result_recheck_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_result_recheck_result_notice
        FOREIGN KEY (bid_result_id, bid_notice_id) REFERENCES bid_notice_results(id, bid_notice_id),
    CONSTRAINT uq_bn_result_recheck_state_context UNIQUE (id, bid_notice_id, phase),
    CONSTRAINT chk_bn_result_recheck_phase CHECK (phase IN ('OPENING_RESULT', 'FINAL_AWARD')),
    CONSTRAINT chk_bn_result_recheck_status CHECK (recheck_status IN ('ACTIVE', 'EXHAUSTED', 'COMPLETED')),
    CONSTRAINT chk_bn_result_recheck_scope CHECK (
        (bid_result_id IS NULL AND phase = 'OPENING_RESULT') OR bid_result_id IS NOT NULL
    ),
    CONSTRAINT chk_bn_result_recheck_lifecycle CHECK (
        (recheck_status = 'ACTIVE' AND next_check_at IS NOT NULL AND exhausted_at IS NULL AND completed_at IS NULL)
        OR (recheck_status = 'EXHAUSTED' AND next_check_at IS NULL AND exhausted_at IS NOT NULL AND completed_at IS NULL)
        OR (recheck_status = 'COMPLETED' AND next_check_at IS NULL AND exhausted_at IS NULL AND completed_at IS NOT NULL)
    )
);

CREATE UNIQUE INDEX uq_bn_result_recheck_discovery_active
    ON bid_notice_result_recheck_states(bid_notice_id)
    WHERE bid_result_id IS NULL AND phase = 'OPENING_RESULT' AND deleted_at IS NULL;
CREATE UNIQUE INDEX uq_bn_result_recheck_result_phase_active
    ON bid_notice_result_recheck_states(bid_result_id, phase)
    WHERE bid_result_id IS NOT NULL AND deleted_at IS NULL;
CREATE INDEX idx_bn_result_recheck_due
    ON bid_notice_result_recheck_states(next_check_at, id)
    WHERE recheck_status = 'ACTIVE' AND deleted_at IS NULL;

-- 같은 due state를 미완료 Run이 중복 선택하지 않도록 reservation 이력과 현재 점유를 함께 보존한다.
CREATE TABLE bid_notice_result_recheck_state_reservations (
    id BIGSERIAL PRIMARY KEY,
    recheck_state_id BIGINT NOT NULL,
    collection_run_id BIGINT NOT NULL,
    target_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    target_stage VARCHAR(20) NOT NULL,
    state_phase VARCHAR(30) NOT NULL,
    target_phase VARCHAR(30) NOT NULL,
    selected_next_check_at TIMESTAMPTZ NOT NULL,
    selected_base_open_at TIMESTAMPTZ,
    reserved_at TIMESTAMPTZ NOT NULL,
    released_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_result_recheck_reservation_target_state UNIQUE (target_id, recheck_state_id),
    CONSTRAINT fk_bn_result_recheck_reservation_state
        FOREIGN KEY (recheck_state_id, bid_notice_id, state_phase)
        REFERENCES bid_notice_result_recheck_states(id, bid_notice_id, phase),
    CONSTRAINT fk_bn_result_recheck_reservation_target
        FOREIGN KEY (target_id, collection_run_id, bid_notice_id, target_stage, target_phase)
        REFERENCES bid_notice_result_collection_targets(
            id, collection_run_id, bid_notice_id, target_stage, recheck_phase
        ),
    CONSTRAINT chk_bn_result_recheck_reservation_target_stage CHECK (target_stage = 'SUMMARY'),
    CONSTRAINT chk_bn_result_recheck_reservation_phases CHECK (
        (target_phase = 'OPENING_RESULT' AND state_phase IN ('OPENING_RESULT', 'FINAL_AWARD'))
        OR (target_phase = 'FINAL_AWARD' AND state_phase = 'FINAL_AWARD')
    ),
    CONSTRAINT chk_bn_result_recheck_reservation_lifecycle CHECK (
        released_at IS NULL OR released_at >= reserved_at
    )
);

CREATE UNIQUE INDEX uq_bn_result_recheck_reservation_active_state
    ON bid_notice_result_recheck_state_reservations(recheck_state_id)
    WHERE released_at IS NULL;
CREATE INDEX idx_bn_result_recheck_reservation_run
    ON bid_notice_result_recheck_state_reservations(collection_run_id, target_id, recheck_state_id);
