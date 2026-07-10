-- 지역명 매핑과 조회에서 parent 조합을 반복하지 않도록 공식 전체 지역명을 보관한다.
-- regions는 현재 지역뿐 아니라 과거/폐지 지역도 표현한다.
-- is_active는 필터 UI에 노출할 현재 지역인지 나타내고, valid_from/valid_to는 공식 사용 기간을 알 때만 채운다.
ALTER TABLE regions
    ADD COLUMN full_name VARCHAR(200),
    ADD COLUMN is_active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN valid_from DATE,
    ADD COLUMN valid_to DATE,
    ADD COLUMN source VARCHAR(80),
    ADD COLUMN source_detail VARCHAR(500),
    ADD COLUMN source_file VARCHAR(500),
    ADD CONSTRAINT chk_regions_valid_period
        CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to),
    ADD CONSTRAINT chk_regions_source
        CHECK (
            source IS NULL
            OR source IN (
                'KIKMIX',
                'LEGAL_DONG_LINK',
                'LINK_NUMBER',
                'CODE_GO_KR_CHANGE_NOTICE',
                'CODE_GO_KR_CHANGE_NOTICE_XLSX',
                'MANUAL_REVIEW'
            )
        ),
    ADD CONSTRAINT chk_regions_source_not_blank CHECK (source IS NULL OR btrim(source) <> ''),
    ADD CONSTRAINT chk_regions_source_detail_not_blank CHECK (source_detail IS NULL OR btrim(source_detail) <> ''),
    ADD CONSTRAINT chk_regions_source_file_not_blank CHECK (source_file IS NULL OR btrim(source_file) <> '');

UPDATE regions
SET full_name = name
WHERE parent_id IS NULL;

UPDATE regions child
SET full_name = parent.name || ' ' || child.name
FROM regions parent
WHERE child.parent_id = parent.id;

ALTER TABLE regions
    ALTER COLUMN full_name SET NOT NULL;

CREATE INDEX idx_regions_full_name
    ON regions(full_name)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_regions_is_active
    ON regions(is_active)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_regions_source
    ON regions(source)
    WHERE source IS NOT NULL
      AND deleted_at IS NULL;

-- 지역명을 어떤 region으로 볼지 찾기 위한 이름 색인이다.
-- "동구"처럼 여러 지역에 존재할 수 있는 이름이 있으므로 normalized_name은 unique로 두지 않는다.
CREATE TABLE region_names (
    id BIGSERIAL PRIMARY KEY,
    region_id BIGINT NOT NULL,
    name VARCHAR(200) NOT NULL,
    normalized_name VARCHAR(200) NOT NULL,
    name_type VARCHAR(40) NOT NULL,
    valid_from DATE,
    valid_to DATE,
    source VARCHAR(80),
    source_detail VARCHAR(500),
    source_file VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_region_names_region
        FOREIGN KEY (region_id)
        REFERENCES regions(id),
    CONSTRAINT chk_region_names_name_not_blank CHECK (btrim(name) <> ''),
    CONSTRAINT chk_region_names_normalized_name_not_blank CHECK (btrim(normalized_name) <> ''),
    CONSTRAINT chk_region_names_name_type
        CHECK (name_type IN ('OFFICIAL_FULL_NAME', 'OFFICIAL_NAME', 'OLD_NAME', 'ALIAS', 'ABBREVIATION')),
    CONSTRAINT chk_region_names_valid_period
        CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to),
    CONSTRAINT chk_region_names_source
        CHECK (
            source IS NULL
            OR source IN (
                'KIKMIX',
                'LEGAL_DONG_LINK',
                'LINK_NUMBER',
                'CODE_GO_KR_CHANGE_NOTICE',
                'CODE_GO_KR_CHANGE_NOTICE_XLSX',
                'MANUAL_REVIEW'
            )
        ),
    CONSTRAINT chk_region_names_source_not_blank CHECK (source IS NULL OR btrim(source) <> ''),
    CONSTRAINT chk_region_names_source_detail_not_blank CHECK (source_detail IS NULL OR btrim(source_detail) <> ''),
    CONSTRAINT chk_region_names_source_file_not_blank CHECK (source_file IS NULL OR btrim(source_file) <> '')
);

CREATE INDEX idx_region_names_normalized_name
    ON region_names(normalized_name)
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX uq_region_names_region_normalized
    ON region_names(region_id, normalized_name)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_region_names_region_id
    ON region_names(region_id)
    WHERE deleted_at IS NULL;

-- 현재 지역을 선택했을 때 검색에 함께 포함할 과거/관련 지역 후보를 저장한다.
-- 방향은 반드시 search_region_id = 사용자가 선택한 현재 지역, target_region_id = 실제 검색에 포함할 지역이다.
CREATE TABLE region_search_mappings (
    id BIGSERIAL PRIMARY KEY,
    mapping_key VARCHAR(100) NOT NULL,
    search_region_id BIGINT NOT NULL,
    target_region_id BIGINT NOT NULL,
    include_descendants BOOLEAN NOT NULL DEFAULT FALSE,
    relation_type VARCHAR(50) NOT NULL,
    confidence VARCHAR(20) NOT NULL,
    review_status VARCHAR(30) NOT NULL DEFAULT 'NEEDS_REVIEW',
    auto_apply BOOLEAN NOT NULL DEFAULT FALSE,
    valid_from DATE,
    valid_to DATE,
    source VARCHAR(80) NOT NULL,
    source_detail VARCHAR(1000),
    source_file VARCHAR(500),
    evidence_count INTEGER NOT NULL DEFAULT 0,
    note VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_region_search_mappings_mapping_key UNIQUE (mapping_key),
    CONSTRAINT fk_region_search_mappings_search_region
        FOREIGN KEY (search_region_id)
        REFERENCES regions(id),
    CONSTRAINT fk_region_search_mappings_target_region
        FOREIGN KEY (target_region_id)
        REFERENCES regions(id),
    CONSTRAINT chk_region_search_mappings_mapping_key_not_blank CHECK (btrim(mapping_key) <> ''),
    CONSTRAINT chk_region_search_mappings_different_regions CHECK (search_region_id <> target_region_id),
    CONSTRAINT chk_region_search_mappings_relation_type
        CHECK (relation_type IN ('RENAMED_OR_RECODED', 'MERGED_OR_RECODED', 'ADMIN_PROMOTION_OR_RECODED')),
    CONSTRAINT chk_region_search_mappings_confidence CHECK (confidence IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT chk_region_search_mappings_review_status
        CHECK (review_status IN ('NEEDS_REVIEW', 'APPROVED', 'REJECTED', 'IGNORED')),
    CONSTRAINT chk_region_search_mappings_source
        CHECK (
            source IN (
                'KIKMIX',
                'LEGAL_DONG_LINK',
                'LINK_NUMBER',
                'KIKMIX_CHILD_OVERLAP',
                'KIKMIX_ADMIN_PROMOTION',
                'KIKMIX_CHILD_OVERLAP+LINK_NUMBER',
                'CODE_GO_KR_CHANGE_NOTICE',
                'CODE_GO_KR_CHANGE_NOTICE_XLSX',
                'TRANSITIVE_REGION_HISTORY',
                'MANUAL_REVIEW'
            )
        ),
    CONSTRAINT chk_region_search_mappings_valid_period
        CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to),
    CONSTRAINT chk_region_search_mappings_evidence_count_non_negative CHECK (evidence_count >= 0),
    CONSTRAINT chk_region_search_mappings_source_detail_not_blank CHECK (source_detail IS NULL OR btrim(source_detail) <> ''),
    CONSTRAINT chk_region_search_mappings_source_file_not_blank CHECK (source_file IS NULL OR btrim(source_file) <> ''),
    CONSTRAINT chk_region_search_mappings_note_not_blank CHECK (note IS NULL OR btrim(note) <> '')
);

CREATE INDEX idx_region_search_mappings_search_region_id
    ON region_search_mappings(search_region_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_region_search_mappings_target_region_id
    ON region_search_mappings(target_region_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_region_search_mappings_review_status
    ON region_search_mappings(review_status)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_region_search_mappings_approved_auto_apply
    ON region_search_mappings(search_region_id)
    WHERE review_status = 'APPROVED'
      AND auto_apply = TRUE
      AND deleted_at IS NULL;

-- 검색 확장 후보가 만들어진 근거를 저장한다.
-- 한 후보에 여러 공식 자료/가공 근거가 붙을 수 있으므로 mapping과 evidence를 분리한다.
CREATE TABLE region_search_mapping_evidences (
    id BIGSERIAL PRIMARY KEY,
    mapping_id BIGINT NOT NULL,
    evidence_no INTEGER NOT NULL,
    source VARCHAR(80) NOT NULL,
    confidence VARCHAR(20) NOT NULL,
    relation_type VARCHAR(50) NOT NULL,
    detail VARCHAR(1000) NOT NULL,
    source_file VARCHAR(500),
    source_row INTEGER,
    link_number VARCHAR(100),
    old_code VARCHAR(20),
    new_code VARCHAR(20),
    successor_code VARCHAR(20),
    overlap_count INTEGER,
    old_child_count INTEGER,
    overlap_ratio NUMERIC(6,4),
    route VARCHAR(1000),
    note VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_region_search_mapping_evidences_mapping
        FOREIGN KEY (mapping_id)
        REFERENCES region_search_mappings(id),
    CONSTRAINT uq_region_search_mapping_evidences_no UNIQUE (mapping_id, evidence_no),
    CONSTRAINT chk_region_search_mapping_evidences_evidence_no_positive CHECK (evidence_no > 0),
    CONSTRAINT chk_region_search_mapping_evidences_source
        CHECK (
            source IN (
                'LINK_NUMBER',
                'KIKMIX_CHILD_OVERLAP',
                'KIKMIX_ADMIN_PROMOTION',
                'CODE_GO_KR_CHANGE_NOTICE_XLSX',
                'TRANSITIVE_REGION_HISTORY',
                'MANUAL_REVIEW'
            )
        ),
    CONSTRAINT chk_region_search_mapping_evidences_confidence CHECK (confidence IN ('HIGH', 'MEDIUM', 'LOW')),
    CONSTRAINT chk_region_search_mapping_evidences_relation_type
        CHECK (relation_type IN ('RENAMED_OR_RECODED', 'MERGED_OR_RECODED', 'ADMIN_PROMOTION_OR_RECODED')),
    CONSTRAINT chk_region_search_mapping_evidences_detail_not_blank CHECK (btrim(detail) <> ''),
    CONSTRAINT chk_region_search_mapping_evidences_source_file_not_blank CHECK (source_file IS NULL OR btrim(source_file) <> ''),
    CONSTRAINT chk_region_search_mapping_evidences_source_row_positive CHECK (source_row IS NULL OR source_row > 0),
    CONSTRAINT chk_region_search_mapping_evidences_overlap_count_non_negative CHECK (overlap_count IS NULL OR overlap_count >= 0),
    CONSTRAINT chk_rsm_evidences_old_child_count_non_negative CHECK (old_child_count IS NULL OR old_child_count >= 0),
    CONSTRAINT chk_region_search_mapping_evidences_overlap_ratio_range
        CHECK (overlap_ratio IS NULL OR (overlap_ratio >= 0 AND overlap_ratio <= 1)),
    CONSTRAINT chk_region_search_mapping_evidences_route_not_blank CHECK (route IS NULL OR btrim(route) <> ''),
    CONSTRAINT chk_region_search_mapping_evidences_note_not_blank CHECK (note IS NULL OR btrim(note) <> '')
);

CREATE INDEX idx_region_search_mapping_evidences_mapping_id
    ON region_search_mapping_evidences(mapping_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_region_search_mapping_evidences_source
    ON region_search_mapping_evidences(source)
    WHERE deleted_at IS NULL;

-- 나라장터 참가가능지역 API 원문 JSON을 보존하는 테이블이다.
-- backend는 원문을 먼저 저장한 뒤 공고별 참가가능지역 row로 정규화한다.
CREATE TABLE bid_notice_participation_region_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    source VARCHAR(30) NOT NULL,
    operation VARCHAR(100) NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    request_params JSONB NOT NULL,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    status VARCHAR(30) NOT NULL,
    item_count INTEGER NOT NULL DEFAULT 0,
    succeeded_item_count INTEGER NOT NULL DEFAULT 0,
    failed_item_count INTEGER NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    collection_run_id BIGINT,
    collection_operation VARCHAR(50),
    request_scope VARCHAR(30) NOT NULL DEFAULT 'WINDOW',
    raw_bid_ntce_no VARCHAR(20),
    raw_bid_ntce_ord VARCHAR(10),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bn_participation_payload_request_key UNIQUE (request_key),
    CONSTRAINT fk_bn_participation_payload_collection_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT chk_bn_participation_payload_request_key_not_blank CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_participation_payload_status
        CHECK (status IN ('RECEIVED', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    CONSTRAINT chk_bn_participation_payload_item_count_non_negative CHECK (item_count >= 0),
    CONSTRAINT chk_bn_participation_payload_succeeded_count_non_negative CHECK (succeeded_item_count >= 0),
    CONSTRAINT chk_bn_participation_payload_failed_count_non_negative CHECK (failed_item_count >= 0),
    CONSTRAINT chk_bn_participation_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR item_count = succeeded_item_count + failed_item_count
        ),
    CONSTRAINT chk_bn_participation_payload_collection_operation
        CHECK (
            collection_operation IS NULL
            OR collection_operation IN ('BID_NOTICE_LIST', 'LICENSE_LIMIT', 'PARTICIPATION_REGION', 'BASE_AMOUNT')
        ),
    CONSTRAINT chk_bn_participation_payload_request_scope
        CHECK (request_scope IN ('BID_NOTICE', 'WINDOW')),
    CONSTRAINT chk_bn_participation_payload_bid_ntce_no_not_blank
        CHECK (raw_bid_ntce_no IS NULL OR btrim(raw_bid_ntce_no) <> ''),
    CONSTRAINT chk_bn_participation_payload_bid_ntce_ord_not_blank
        CHECK (raw_bid_ntce_ord IS NULL OR btrim(raw_bid_ntce_ord) <> '')
);

CREATE INDEX idx_bn_participation_payloads_operation
    ON bid_notice_participation_region_source_payloads(operation)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_participation_payloads_status
    ON bid_notice_participation_region_source_payloads(status)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_participation_payloads_fetched_at
    ON bid_notice_participation_region_source_payloads(fetched_at)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_participation_payloads_collection_run_id
    ON bid_notice_participation_region_source_payloads(collection_run_id)
    WHERE collection_run_id IS NOT NULL
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_participation_payloads_request_scope
    ON bid_notice_participation_region_source_payloads(request_scope)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_participation_payloads_notice_key
    ON bid_notice_participation_region_source_payloads(raw_bid_ntce_no, raw_bid_ntce_ord)
    WHERE deleted_at IS NULL;

-- 참가가능지역은 지역 코드가 아니라 원문 지역명으로 내려오므로 원문과 매핑 상태를 함께 보관한다.
ALTER TABLE bid_notice_participation_regions
    ALTER COLUMN region_id DROP NOT NULL,
    ADD COLUMN raw_region_name VARCHAR(200),
    ADD COLUMN normalized_region_name VARCHAR(200),
    ADD COLUMN mapping_status VARCHAR(40),
    ADD COLUMN limit_sequence_no INTEGER,
    ADD COLUMN source_payload_id BIGINT,
    ADD CONSTRAINT fk_bn_pr_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_participation_region_source_payloads(id);

UPDATE bid_notice_participation_regions participation_region
SET
    raw_region_name = region.full_name,
    normalized_region_name = region.full_name,
    mapping_status = 'MATCHED_EXACT'
FROM regions region
WHERE participation_region.region_id = region.id;

ALTER TABLE bid_notice_participation_regions
    ALTER COLUMN raw_region_name SET NOT NULL,
    ALTER COLUMN mapping_status SET NOT NULL,
    ADD CONSTRAINT chk_bn_pr_raw_region_name_not_blank CHECK (btrim(raw_region_name) <> ''),
    ADD CONSTRAINT chk_bn_pr_normalized_region_name_not_blank
        CHECK (normalized_region_name IS NULL OR btrim(normalized_region_name) <> ''),
    ADD CONSTRAINT chk_bn_pr_mapping_status
        CHECK (mapping_status IN ('MATCHED_EXACT', 'MATCHED_BY_NORMALIZATION', 'MATCHED_BY_ALIAS', 'NEEDS_REVIEW', 'UNMATCHED')),
    ADD CONSTRAINT chk_bn_pr_limit_sequence_no_positive
        CHECK (limit_sequence_no IS NULL OR limit_sequence_no > 0);

CREATE INDEX idx_bn_pr_region_id
    ON bid_notice_participation_regions(region_id)
    WHERE region_id IS NOT NULL
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_pr_source_payload_id
    ON bid_notice_participation_regions(source_payload_id)
    WHERE source_payload_id IS NOT NULL
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_pr_mapping_status
    ON bid_notice_participation_regions(mapping_status)
    WHERE deleted_at IS NULL;

-- 같은 공고의 같은 제한순번/원문 지역명이 재처리 때 중복 저장되지 않도록 한다.
CREATE UNIQUE INDEX uq_bn_pr_notice_limit_raw_region
    ON bid_notice_participation_regions(bid_notice_id, COALESCE(limit_sequence_no, -1), raw_region_name)
    WHERE deleted_at IS NULL;

-- 원문 JSON 안의 개별 row 처리 실패를 남기는 테이블이다.
-- 부분 성공일 때 어떤 row가 빠졌는지 추적하고 후속 보정 대상으로 삼는다.
CREATE TABLE bid_notice_participation_region_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    source_item_key VARCHAR(250),
    raw_bid_ntce_no VARCHAR(20),
    raw_bid_ntce_ord VARCHAR(10),
    raw_region_name VARCHAR(200),
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_participation_failures_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_participation_region_source_payloads(id),
    CONSTRAINT uq_bn_participation_failures_source_item
        UNIQUE (source_payload_id, item_index),
    CONSTRAINT chk_bn_participation_failures_item_index_non_negative CHECK (item_index >= 0),
    CONSTRAINT chk_bn_participation_failures_resolution_status
        CHECK (resolution_status IN ('OPEN', 'RESOLVED', 'IGNORED'))
);

CREATE INDEX idx_bn_participation_failures_source_payload_id
    ON bid_notice_participation_region_failures(source_payload_id);

CREATE INDEX idx_bn_participation_failures_resolution_status
    ON bid_notice_participation_region_failures(resolution_status);
