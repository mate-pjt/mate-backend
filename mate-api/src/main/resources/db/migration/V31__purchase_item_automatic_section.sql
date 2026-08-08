-- MAT-61 물품·용역 구매품목 자동 수집, staging, 현재 section 계약.
ALTER TABLE nara_collection_run_operations
    DROP CONSTRAINT chk_nara_collection_run_operations_operation,
    ADD CONSTRAINT chk_nara_collection_run_operations_operation
        CHECK (operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT', 'PURCHASE_ITEM'));

ALTER TABLE nara_source_payload_processing_jobs
    DROP CONSTRAINT chk_nara_source_payload_jobs_payload_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_payload_type
        CHECK (payload_type IN ('PARTICIPATION_REGION', 'BID_NOTICE_LIST', 'LICENSE_LIMIT', 'BASE_AMOUNT', 'PURCHASE_ITEM')),
    DROP CONSTRAINT chk_nara_source_payload_jobs_collection_operation,
    ADD CONSTRAINT chk_nara_source_payload_jobs_collection_operation
        CHECK (collection_operation IS NULL OR collection_operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT', 'PURCHASE_ITEM')),
    DROP CONSTRAINT chk_nara_source_payload_jobs_query_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_query_type
        CHECK (
            (payload_type = 'BID_NOTICE_LIST' AND query_type IS NOT NULL AND query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO', 'CHANGED_AT'))
            OR (payload_type = 'PURCHASE_ITEM' AND query_type IS NOT NULL AND query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO'))
            OR (payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM') AND query_type IS NULL)
        ),
    DROP CONSTRAINT chk_nara_source_payload_jobs_business_type,
    ADD CONSTRAINT chk_nara_source_payload_jobs_business_type
        CHECK (
            (payload_type = 'BID_NOTICE_LIST' AND business_type IS NOT NULL AND business_type IN ('CONSTRUCTION', 'GOODS', 'SERVICE'))
            OR (payload_type = 'PURCHASE_ITEM' AND business_type IS NOT NULL AND business_type IN ('GOODS', 'SERVICE'))
            OR (payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM') AND business_type IS NULL)
        ),
    -- 구매품목은 원문 페이지를 끝까지 해석했지만 모든 item이 실패한 경우도 처리 완료다.
    -- 기존 payload type의 PARTIALLY_PROCESSED 의미는 성공·실패 item이 모두 존재하는 경우로 유지한다.
    DROP CONSTRAINT chk_nara_source_payload_jobs_partial_counts,
    ADD CONSTRAINT chk_nara_source_payload_jobs_partial_counts
        CHECK (
            status <> 'PARTIALLY_PROCESSED'
            OR (payload_type = 'PURCHASE_ITEM' AND failed_item_count > 0)
            OR (
                payload_type <> 'PURCHASE_ITEM'
                AND succeeded_item_count > 0
                AND failed_item_count > 0
            )
        );

DROP INDEX uq_nara_source_payload_jobs_other_page;
CREATE UNIQUE INDEX uq_nara_source_payload_jobs_other_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, page_no)
    WHERE collection_run_id IS NOT NULL AND page_no IS NOT NULL AND deleted_at IS NULL
      AND payload_type NOT IN ('BID_NOTICE_LIST', 'PURCHASE_ITEM');

CREATE UNIQUE INDEX uq_nara_source_payload_jobs_purchase_window_page
    ON nara_source_payload_processing_jobs(collection_run_id, collection_operation, business_type, query_type, page_no)
    WHERE collection_run_id IS NOT NULL AND page_no IS NOT NULL AND deleted_at IS NULL
      AND payload_type = 'PURCHASE_ITEM' AND query_type = 'REGISTERED_AT';

CREATE TABLE bid_notice_purchase_item_collection_targets (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    business_type VARCHAR(20) NOT NULL,
    selected_source_version_at TIMESTAMPTZ,
    direct_request_key VARCHAR(250) NOT NULL,
    outcome VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    expected_direct_payload_count INTEGER,
    external_failure_event_id BIGINT,
    resolved_at TIMESTAMPTZ,
    apply_result VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_target_run_notice UNIQUE (collection_run_id, bid_notice_id),
    CONSTRAINT uq_bn_purchase_target_direct_key UNIQUE (direct_request_key),
    CONSTRAINT fk_bn_purchase_target_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_purchase_target_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT chk_bn_purchase_target_business CHECK (business_type IN ('GOODS', 'SERVICE')),
    CONSTRAINT chk_bn_purchase_target_outcome CHECK (outcome IN ('PENDING', 'SOURCE_RECEIVED', 'EXTERNAL_FAILED')),
    CONSTRAINT chk_bn_purchase_target_apply CHECK (apply_result IN ('PENDING', 'APPLIED', 'SUPERSEDED', 'FAILED_RETAINED')),
    CONSTRAINT chk_bn_purchase_target_expected CHECK (expected_direct_payload_count IS NULL OR expected_direct_payload_count > 0),
    CONSTRAINT chk_bn_purchase_target_resolution CHECK (
        (outcome = 'PENDING' AND resolved_at IS NULL AND external_failure_event_id IS NULL)
        OR (outcome = 'SOURCE_RECEIVED' AND resolved_at IS NOT NULL AND external_failure_event_id IS NULL)
        OR (outcome = 'EXTERNAL_FAILED' AND resolved_at IS NOT NULL AND external_failure_event_id IS NOT NULL)
    )
);

CREATE INDEX idx_bn_purchase_target_run_outcome
    ON bid_notice_purchase_item_collection_targets(collection_run_id, outcome, id);

CREATE TABLE bid_notice_purchase_item_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    processing_job_id BIGINT NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    source VARCHAR(30) NOT NULL,
    source_operation VARCHAR(100) NOT NULL,
    collection_mode VARCHAR(30) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    collection_run_id BIGINT NOT NULL,
    collection_operation VARCHAR(50) NOT NULL,
    business_type VARCHAR(20) NOT NULL,
    query_type VARCHAR(30) NOT NULL,
    page_no INTEGER NOT NULL,
    collection_target_id BIGINT,
    target_page_count INTEGER,
    item_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bn_purchase_payload_job UNIQUE (processing_job_id),
    CONSTRAINT uq_bn_purchase_payload_request_key UNIQUE (request_key),
    CONSTRAINT uq_bn_purchase_payload_target_page UNIQUE (collection_target_id, page_no),
    CONSTRAINT fk_bn_purchase_payload_job FOREIGN KEY (processing_job_id) REFERENCES nara_source_payload_processing_jobs(id),
    CONSTRAINT fk_bn_purchase_payload_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_purchase_payload_target FOREIGN KEY (collection_target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT chk_bn_purchase_payload_source CHECK (source = 'NARA'),
    CONSTRAINT chk_bn_purchase_payload_operation CHECK (collection_operation = 'PURCHASE_ITEM'),
    CONSTRAINT chk_bn_purchase_payload_business CHECK (business_type IN ('GOODS', 'SERVICE')),
    CONSTRAINT chk_bn_purchase_payload_query CHECK (query_type IN ('REGISTERED_AT', 'BID_NOTICE_NO')),
    CONSTRAINT chk_bn_purchase_payload_page CHECK (page_no > 0),
    CONSTRAINT chk_bn_purchase_payload_item_count CHECK (item_count >= 0),
    CONSTRAINT chk_bn_purchase_payload_scope CHECK (
        (query_type = 'REGISTERED_AT' AND collection_target_id IS NULL AND target_page_count IS NULL)
        OR (query_type = 'BID_NOTICE_NO' AND collection_target_id IS NOT NULL AND target_page_count > 0 AND page_no <= target_page_count)
    )
);

CREATE INDEX idx_bn_purchase_payload_run ON bid_notice_purchase_item_source_payloads(collection_run_id, query_type, business_type, page_no)
    WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_purchase_item_target_payloads (
    target_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (target_id, source_payload_id),
    CONSTRAINT fk_bn_purchase_target_payload_target FOREIGN KEY (target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT fk_bn_purchase_target_payload_source FOREIGN KEY (source_payload_id) REFERENCES bid_notice_purchase_item_source_payloads(id)
);

CREATE TABLE bid_notice_purchase_item_source_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    collection_target_id BIGINT,
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_failure_payload_item UNIQUE (source_payload_id, item_index),
    CONSTRAINT fk_bn_purchase_failure_payload FOREIGN KEY (source_payload_id) REFERENCES bid_notice_purchase_item_source_payloads(id),
    CONSTRAINT fk_bn_purchase_failure_target FOREIGN KEY (collection_target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT chk_bn_purchase_failure_item_index CHECK (item_index >= 0),
    CONSTRAINT chk_bn_purchase_failure_resolution CHECK (resolution_status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT chk_bn_purchase_failure_resolution_time CHECK (
        (resolution_status = 'OPEN' AND resolved_at IS NULL) OR (resolution_status = 'RESOLVED' AND resolved_at IS NOT NULL)
    )
);

CREATE TABLE bid_notice_purchase_item_collection_failure_events (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL,
    direct_request_key VARCHAR(250) NOT NULL,
    error_code VARCHAR(100) NOT NULL,
    error_message VARCHAR(1000) NOT NULL,
    failed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_collection_failure UNIQUE (target_id, direct_request_key),
    CONSTRAINT fk_bn_purchase_collection_failure_target FOREIGN KEY (target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT chk_bn_purchase_collection_failure_error CHECK (btrim(error_code) <> '' AND btrim(error_message) <> '')
);

ALTER TABLE bid_notice_purchase_item_collection_targets
    ADD CONSTRAINT fk_bn_purchase_target_external_failure
        FOREIGN KEY (external_failure_event_id) REFERENCES bid_notice_purchase_item_collection_failure_events(id);

CREATE TABLE bid_notice_purchase_item_staging_rows (
    id BIGSERIAL PRIMARY KEY,
    target_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    source_item_index INTEGER NOT NULL,
    bid_clsfc_no VARCHAR(50) NOT NULL,
    product_sequence_no INTEGER NOT NULL,
    item_classification_no VARCHAR(50),
    item_classification_name VARCHAR(500),
    detailed_item_no VARCHAR(50),
    detailed_item_name VARCHAR(500),
    specification VARCHAR(2000),
    quantity NUMERIC(24, 6),
    unit VARCHAR(100),
    unit_price NUMERIC(24, 2),
    delivery_deadline VARCHAR(500),
    delivery_days INTEGER,
    delivery_place VARCHAR(1000),
    delivery_condition VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_staging_source_item UNIQUE (target_id, source_payload_id, source_item_index),
    CONSTRAINT fk_bn_purchase_staging_target FOREIGN KEY (target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT fk_bn_purchase_staging_payload FOREIGN KEY (source_payload_id) REFERENCES bid_notice_purchase_item_source_payloads(id),
    CONSTRAINT chk_bn_purchase_staging_sequence CHECK (product_sequence_no > 0),
    CONSTRAINT chk_bn_purchase_staging_quantity CHECK (quantity IS NULL OR quantity >= 0),
    CONSTRAINT chk_bn_purchase_staging_unit_price CHECK (unit_price IS NULL OR unit_price >= 0),
    CONSTRAINT chk_bn_purchase_staging_delivery_days CHECK (delivery_days IS NULL OR delivery_days >= 0)
);

CREATE INDEX idx_bn_purchase_staging_target_key
    ON bid_notice_purchase_item_staging_rows(target_id, bid_clsfc_no, product_sequence_no, id);

CREATE TABLE bid_notice_purchase_items (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    bid_clsfc_no VARCHAR(50) NOT NULL,
    product_sequence_no INTEGER NOT NULL,
    item_classification_no VARCHAR(50),
    item_classification_name VARCHAR(500),
    detailed_item_no VARCHAR(50),
    detailed_item_name VARCHAR(500),
    specification VARCHAR(2000),
    quantity NUMERIC(24, 6),
    unit VARCHAR(100),
    unit_price NUMERIC(24, 2),
    delivery_deadline VARCHAR(500),
    delivery_days INTEGER,
    delivery_place VARCHAR(1000),
    delivery_condition VARCHAR(1000),
    last_source_payload_id BIGINT NOT NULL,
    last_target_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_purchase_item_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_purchase_item_payload FOREIGN KEY (last_source_payload_id) REFERENCES bid_notice_purchase_item_source_payloads(id),
    CONSTRAINT fk_bn_purchase_item_target FOREIGN KEY (last_target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT chk_bn_purchase_item_sequence CHECK (product_sequence_no > 0)
);

CREATE UNIQUE INDEX uq_bn_purchase_item_active_key
    ON bid_notice_purchase_items(bid_notice_id, bid_clsfc_no, product_sequence_no) WHERE deleted_at IS NULL;
CREATE INDEX idx_bn_purchase_item_notice ON bid_notice_purchase_items(bid_notice_id, product_sequence_no, id) WHERE deleted_at IS NULL;

CREATE TABLE bid_notice_purchase_item_section_states (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    status VARCHAR(30) NOT NULL,
    applied_source_version_at TIMESTAMPTZ,
    applied_target_id BIGINT NOT NULL,
    last_successful_collected_at TIMESTAMPTZ,
    last_attempted_at TIMESTAMPTZ NOT NULL,
    collection_run_id BIGINT NOT NULL,
    error_code VARCHAR(100),
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_purchase_section_notice UNIQUE (bid_notice_id),
    CONSTRAINT fk_bn_purchase_section_notice FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_purchase_section_target FOREIGN KEY (applied_target_id) REFERENCES bid_notice_purchase_item_collection_targets(id),
    CONSTRAINT fk_bn_purchase_section_run FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id),
    CONSTRAINT chk_bn_purchase_section_status CHECK (status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED')),
    CONSTRAINT chk_bn_purchase_section_error CHECK (
        (status = 'FETCH_FAILED' AND error_code IS NOT NULL AND error_message IS NOT NULL)
        OR (status IN ('HAS_ROWS', 'NO_ROWS') AND error_code IS NULL AND error_message IS NULL)
    )
);
