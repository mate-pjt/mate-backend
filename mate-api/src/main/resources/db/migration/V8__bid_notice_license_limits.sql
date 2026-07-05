-- 나라장터 면허제한 API 원문 응답을 보존하는 snapshot 테이블이다.
-- backend는 원문을 먼저 저장한 뒤 제한그룹/요구조건/허용업종으로 정규화한다.
CREATE TABLE bid_notice_license_limit_source_payloads (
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
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bn_license_payload_request_key UNIQUE (request_key),
    CONSTRAINT chk_bn_license_payload_request_key_not_blank CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_license_payload_status
        CHECK (status IN ('RECEIVED', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    CONSTRAINT chk_bn_license_payload_item_count_non_negative CHECK (item_count >= 0),
    CONSTRAINT chk_bn_license_payload_succeeded_count_non_negative CHECK (succeeded_item_count >= 0),
    CONSTRAINT chk_bn_license_payload_failed_count_non_negative CHECK (failed_item_count >= 0),
    CONSTRAINT chk_bn_license_payload_processed_has_counts
        CHECK (
            status NOT IN ('PROCESSED', 'PARTIALLY_PROCESSED')
            OR item_count = succeeded_item_count + failed_item_count
        )
);

CREATE INDEX idx_bn_license_payloads_operation
    ON bid_notice_license_limit_source_payloads(operation)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_payloads_status
    ON bid_notice_license_limit_source_payloads(status)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_payloads_fetched_at
    ON bid_notice_license_limit_source_payloads(fetched_at)
    WHERE deleted_at IS NULL;

-- 서로 다른 제한그룹은 OR 조건이다.
-- bid_notice_id가 null이면 원본 공고를 아직 backend 공고와 매칭하지 못한 상태다.
CREATE TABLE bid_notice_license_limit_groups (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT,
    source_payload_id BIGINT NOT NULL,
    group_no INTEGER NOT NULL,
    relation_to_other_groups VARCHAR(10) NOT NULL DEFAULT 'OR',
    raw_bid_ntce_no VARCHAR(20) NOT NULL,
    raw_bid_ntce_ord VARCHAR(10) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_license_groups_bid_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_license_groups_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_license_limit_source_payloads(id),
    CONSTRAINT chk_bn_license_groups_group_no_positive CHECK (group_no > 0),
    CONSTRAINT chk_bn_license_groups_relation CHECK (relation_to_other_groups IN ('OR')),
    CONSTRAINT uq_bn_license_groups_source_group
        UNIQUE (source_payload_id, raw_bid_ntce_no, raw_bid_ntce_ord, group_no)
);

CREATE INDEX idx_bn_license_groups_bid_notice_id
    ON bid_notice_license_limit_groups(bid_notice_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_groups_source_payload_id
    ON bid_notice_license_limit_groups(source_payload_id)
    WHERE deleted_at IS NULL;

-- 같은 제한그룹 안의 제한순번은 AND 조건이다.
-- required_industry_id가 null이어도 원문 조건은 보존한다.
CREATE TABLE bid_notice_license_limit_requirements (
    id BIGSERIAL PRIMARY KEY,
    group_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    sequence_no INTEGER NOT NULL,
    required_industry_id BIGINT,
    raw_license_name VARCHAR(500),
    parsed_license_name VARCHAR(300),
    parsed_license_code VARCHAR(20),
    major_field_raw TEXT,
    relation_within_group VARCHAR(10) NOT NULL DEFAULT 'AND',
    mapping_status VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_license_requirements_group
        FOREIGN KEY (group_id)
        REFERENCES bid_notice_license_limit_groups(id),
    CONSTRAINT fk_bn_license_requirements_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_license_limit_source_payloads(id),
    CONSTRAINT fk_bn_license_requirements_industry
        FOREIGN KEY (required_industry_id)
        REFERENCES industries(id),
    CONSTRAINT chk_bn_license_requirements_sequence_positive CHECK (sequence_no > 0),
    CONSTRAINT chk_bn_license_requirements_relation CHECK (relation_within_group IN ('AND')),
    CONSTRAINT chk_bn_license_requirements_mapping_status
        CHECK (mapping_status IN ('MATCHED_BY_CODE', 'MATCHED_BY_NAME', 'AMBIGUOUS_NAME', 'UNMAPPED')),
    CONSTRAINT uq_bn_license_requirements_group_sequence
        UNIQUE (group_id, sequence_no)
);

CREATE INDEX idx_bn_license_requirements_group_id
    ON bid_notice_license_limit_requirements(group_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_requirements_industry_id
    ON bid_notice_license_limit_requirements(required_industry_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_requirements_source_payload_id
    ON bid_notice_license_limit_requirements(source_payload_id)
    WHERE deleted_at IS NULL;

-- 허용업종목록은 해당 요구조건을 대신 만족할 수 있는 OR 후보 목록이다.
-- industry_id가 null이어도 원문 후보는 보존한다.
CREATE TABLE bid_notice_license_limit_allowed_industries (
    id BIGSERIAL PRIMARY KEY,
    requirement_id BIGINT NOT NULL,
    industry_id BIGINT,
    raw_industry_name VARCHAR(500),
    parsed_industry_name VARCHAR(300),
    parsed_industry_code VARCHAR(20),
    mapping_status VARCHAR(40) NOT NULL,
    relation_within_requirement VARCHAR(10) NOT NULL DEFAULT 'OR',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_license_allowed_requirement
        FOREIGN KEY (requirement_id)
        REFERENCES bid_notice_license_limit_requirements(id),
    CONSTRAINT fk_bn_license_allowed_industry
        FOREIGN KEY (industry_id)
        REFERENCES industries(id),
    CONSTRAINT chk_bn_license_allowed_relation CHECK (relation_within_requirement IN ('OR')),
    CONSTRAINT chk_bn_license_allowed_mapping_status
        CHECK (mapping_status IN ('MATCHED_BY_CODE', 'MATCHED_BY_NAME', 'AMBIGUOUS_NAME', 'UNMAPPED'))
);

CREATE INDEX idx_bn_license_allowed_requirement_id
    ON bid_notice_license_limit_allowed_industries(requirement_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_license_allowed_industry_id
    ON bid_notice_license_limit_allowed_industries(industry_id)
    WHERE deleted_at IS NULL;

-- payload 안의 개별 row 처리 실패를 남기는 테이블이다.
-- 전체 실패가 아니라 부분 실패일 때 어떤 row가 빠졌는지 운영자가 추적할 수 있게 한다.
CREATE TABLE bid_notice_license_limit_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    source_item_key VARCHAR(250),
    raw_bid_ntce_no VARCHAR(20),
    raw_bid_ntce_ord VARCHAR(10),
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_license_failures_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_license_limit_source_payloads(id),
    CONSTRAINT uq_bn_license_failures_source_item
        UNIQUE (source_payload_id, item_index),
    CONSTRAINT chk_bn_license_failures_item_index_non_negative CHECK (item_index >= 0),
    CONSTRAINT chk_bn_license_failures_resolution_status
        CHECK (resolution_status IN ('OPEN', 'RESOLVED', 'IGNORED'))
);

CREATE INDEX idx_bn_license_failures_source_payload_id
    ON bid_notice_license_limit_failures(source_payload_id);

CREATE INDEX idx_bn_license_failures_resolution_status
    ON bid_notice_license_limit_failures(resolution_status);

-- 공고-업종 연결 테이블은 여러 출처의 검색 색인이 들어올 수 있으므로 source_type을 추가한다.
-- 기존 row는 현재까지 면허제한 기반으로만 사용했으므로 LICENSE_LIMIT로 채운다.
ALTER TABLE bid_notice_industries
    ADD COLUMN source_type VARCHAR(40) NOT NULL DEFAULT 'LICENSE_LIMIT',
    ADD CONSTRAINT chk_bn_i_source_type CHECK (source_type IN ('LICENSE_LIMIT'));

WITH duplicated_active_indexes AS (
    SELECT
        id,
        ROW_NUMBER() OVER (
            PARTITION BY bid_notice_id, industry_id, source_type
            ORDER BY id
        ) AS row_number
    FROM bid_notice_industries
    WHERE deleted_at IS NULL
)
UPDATE bid_notice_industries
SET
    deleted_at = CURRENT_TIMESTAMP,
    updated_at = CURRENT_TIMESTAMP
FROM duplicated_active_indexes
WHERE bid_notice_industries.id = duplicated_active_indexes.id
  AND duplicated_active_indexes.row_number > 1;

CREATE INDEX idx_bn_i_industry_id
    ON bid_notice_industries(industry_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_i_source_type
    ON bid_notice_industries(source_type)
    WHERE deleted_at IS NULL;

CREATE UNIQUE INDEX uq_bn_i_bid_notice_industry_source_active
    ON bid_notice_industries(bid_notice_id, industry_id, source_type)
    WHERE deleted_at IS NULL;
