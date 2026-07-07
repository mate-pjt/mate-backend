-- Airflow가 하나의 시간 범위로 실행한 나라장터 수집 묶음을 저장한다.
-- 같은 collection_run_key가 다시 들어오면 같은 수집 묶음으로 취급해 재시도를 멱등 처리한다.
CREATE TABLE nara_collection_runs (
    id BIGSERIAL PRIMARY KEY,
    collection_run_key VARCHAR(250) NOT NULL,
    collection_mode VARCHAR(30) NOT NULL,
    window_start TIMESTAMPTZ NOT NULL,
    window_end TIMESTAMPTZ NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'RUNNING',
    started_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    completed_at TIMESTAMPTZ,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_nara_collection_runs_key UNIQUE (collection_run_key),
    CONSTRAINT chk_nara_collection_runs_key_not_blank CHECK (btrim(collection_run_key) <> ''),
    CONSTRAINT chk_nara_collection_runs_mode
        CHECK (collection_mode IN ('INCREMENTAL', 'BACKFILL', 'MANUAL_REPAIR')),
    CONSTRAINT chk_nara_collection_runs_status
        CHECK (status IN ('RUNNING', 'COMPLETED', 'PARTIALLY_FAILED', 'FAILED')),
    CONSTRAINT chk_nara_collection_runs_window CHECK (window_start <= window_end)
);

CREATE INDEX idx_nara_collection_runs_window
    ON nara_collection_runs(window_start, window_end)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_nara_collection_runs_status
    ON nara_collection_runs(status)
    WHERE deleted_at IS NULL;

-- 수집 묶음 안에서 공고 목록, 면허제한 같은 개별 작업의 진행 상태를 저장한다.
-- 작업 완료 선언 API는 이 테이블을 기준으로 중복 호출과 선후관계를 판단한다.
CREATE TABLE nara_collection_run_operations (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    operation VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    total_count INTEGER NOT NULL DEFAULT 0,
    fetched_count INTEGER NOT NULL DEFAULT 0,
    source_payload_count INTEGER NOT NULL DEFAULT 0,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_nara_collection_run_operations_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT uq_nara_collection_run_operations_run_operation
        UNIQUE (collection_run_id, operation),
    CONSTRAINT chk_nara_collection_run_operations_operation
        CHECK (operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')),
    CONSTRAINT chk_nara_collection_run_operations_status
        CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'PARTIALLY_FAILED', 'FAILED')),
    CONSTRAINT chk_nara_collection_run_operations_total_count CHECK (total_count >= 0),
    CONSTRAINT chk_nara_collection_run_operations_fetched_count CHECK (fetched_count >= 0),
    CONSTRAINT chk_nara_collection_run_operations_payload_count CHECK (source_payload_count >= 0)
);

CREATE INDEX idx_nara_collection_run_operations_run_id
    ON nara_collection_run_operations(collection_run_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_nara_collection_run_operations_status
    ON nara_collection_run_operations(status)
    WHERE deleted_at IS NULL;

-- 공고 목록 원문 JSON을 정규화했을 때 이번 수집 묶음에서 발견한 공고를 공고 단위로 기록한다.
-- 면허제한 작업 완료 선언 시 이 목록과 면허제한 결과를 비교해 NO_ROWS 상태를 확정한다.
CREATE TABLE nara_collection_run_notices (
    id BIGSERIAL PRIMARY KEY,
    collection_run_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    bid_ntce_no VARCHAR(20) NOT NULL,
    bid_ntce_ord VARCHAR(10) NOT NULL,
    source_payload_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_nara_collection_run_notices_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_nara_collection_run_notices_bid_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT fk_nara_collection_run_notices_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_source_payloads(id),
    CONSTRAINT chk_nara_collection_run_notices_bid_ntce_no_not_blank CHECK (btrim(bid_ntce_no) <> ''),
    CONSTRAINT chk_nara_collection_run_notices_bid_ntce_ord_not_blank CHECK (btrim(bid_ntce_ord) <> '')
);

CREATE UNIQUE INDEX uq_nara_collection_run_notices_run_bid_notice_active
    ON nara_collection_run_notices(collection_run_id, bid_notice_id)
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX uq_nara_collection_run_notices_run_notice_key_active
    ON nara_collection_run_notices(collection_run_id, bid_ntce_no, bid_ntce_ord)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_nara_collection_run_notices_bid_notice_id
    ON nara_collection_run_notices(bid_notice_id)
    WHERE deleted_at IS NULL;

-- 공고별 추가 정보 수집 상태를 저장한다.
-- HAS_ROWS/NO_ROWS/FETCH_FAILED를 분리해 원문 JSON을 매번 다시 해석하지 않고 현재 상태를 조회할 수 있게 한다.
CREATE TABLE bid_notice_enrichment_statuses (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    enrichment_type VARCHAR(50) NOT NULL,
    status VARCHAR(30) NOT NULL,
    collection_run_id BIGINT,
    source_payload_id BIGINT,
    processed_at TIMESTAMPTZ,
    error_message VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bid_notice_enrichment_statuses_bid_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT fk_bid_notice_enrichment_statuses_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT chk_bid_notice_enrichment_statuses_type
        CHECK (enrichment_type IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')),
    CONSTRAINT chk_bid_notice_enrichment_statuses_status
        CHECK (status IN ('UNKNOWN', 'HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED'))
);

CREATE UNIQUE INDEX uq_bid_notice_enrichment_statuses_notice_type_active
    ON bid_notice_enrichment_statuses(bid_notice_id, enrichment_type)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bid_notice_enrichment_statuses_run_id
    ON bid_notice_enrichment_statuses(collection_run_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bid_notice_enrichment_statuses_status
    ON bid_notice_enrichment_statuses(enrichment_type, status)
    WHERE deleted_at IS NULL;

-- 기존 공고 목록 원문 JSON 저장 row가 어느 수집 묶음과 작업에서 왔는지 연결한다.
ALTER TABLE bid_notice_source_payloads
    ADD COLUMN collection_run_id BIGINT,
    ADD COLUMN collection_operation VARCHAR(50),
    ADD CONSTRAINT fk_bid_notice_source_payloads_collection_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    ADD CONSTRAINT chk_bid_notice_source_payloads_collection_operation
        CHECK (
            collection_operation IS NULL
            OR collection_operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')
        );

CREATE INDEX idx_bid_notice_source_payloads_collection_run_id
    ON bid_notice_source_payloads(collection_run_id)
    WHERE collection_run_id IS NOT NULL
      AND deleted_at IS NULL;

-- 기존 면허제한 원문 JSON 저장 row가 단건 조회인지, 시간 범위 조회인지 구분할 수 있게 한다.
ALTER TABLE bid_notice_license_limit_source_payloads
    ADD COLUMN collection_run_id BIGINT,
    ADD COLUMN collection_operation VARCHAR(50),
    ADD COLUMN request_scope VARCHAR(30) NOT NULL DEFAULT 'BID_NOTICE',
    ADD CONSTRAINT fk_bn_license_payloads_collection_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    ADD CONSTRAINT chk_bn_license_payloads_collection_operation
        CHECK (
            collection_operation IS NULL
            OR collection_operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')
        ),
    ADD CONSTRAINT chk_bn_license_payloads_request_scope
        CHECK (request_scope IN ('BID_NOTICE', 'WINDOW'));

CREATE INDEX idx_bn_license_payloads_collection_run_id
    ON bid_notice_license_limit_source_payloads(collection_run_id)
    WHERE collection_run_id IS NOT NULL
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_license_payloads_request_scope
    ON bid_notice_license_limit_source_payloads(request_scope)
    WHERE deleted_at IS NULL;
