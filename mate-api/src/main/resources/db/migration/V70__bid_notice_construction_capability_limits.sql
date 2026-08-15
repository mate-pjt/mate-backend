-- 공고 목록 원문에 포함된 시공능력평가금액 제한을 V8 면허 제한과 분리해 보존한다.
-- 두 sibling 모델은 물리 FK 없이 group_no + raw_industry_code로 application에서 조합할 수 있다.
ALTER TABLE industry_reference_mappings
    ADD CONSTRAINT uq_industry_reference_mappings_id_target
        UNIQUE (id, target_industry_id);

CREATE TABLE bid_notice_construction_capability_limits (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    source_notice_item_index INTEGER NOT NULL,
    group_no INTEGER NOT NULL,
    sequence_no INTEGER NOT NULL,
    raw_entry VARCHAR(1000) NOT NULL,
    raw_industry_name VARCHAR(200) NOT NULL,
    raw_industry_code VARCHAR(20) NOT NULL,
    required_amount_krw NUMERIC(20, 0) NOT NULL,
    mapping_status VARCHAR(30) NOT NULL,
    matched_industry_id BIGINT,
    industry_reference_mapping_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_capability_limits_source_payload
        FOREIGN KEY (source_payload_id) REFERENCES bid_notice_source_payloads(id),
    CONSTRAINT fk_bn_capability_limits_bid_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id),
    CONSTRAINT fk_bn_capability_limits_industry
        FOREIGN KEY (matched_industry_id) REFERENCES industries(id),
    CONSTRAINT fk_bn_capability_limits_mapping_target
        FOREIGN KEY (industry_reference_mapping_id, matched_industry_id)
        REFERENCES industry_reference_mappings(id, target_industry_id),
    CONSTRAINT uq_bn_capability_limits_source_entry
        UNIQUE (source_payload_id, bid_notice_id, group_no, sequence_no),
    CONSTRAINT chk_bn_capability_limits_positions
        CHECK (source_notice_item_index >= 0 AND group_no > 0 AND sequence_no > 0),
    CONSTRAINT chk_bn_capability_limits_raw_fields
        CHECK (
            btrim(raw_entry) <> '' AND char_length(raw_entry) <= 1000
            AND btrim(raw_industry_name) <> '' AND char_length(raw_industry_name) <= 200
            AND btrim(raw_industry_code) <> '' AND char_length(raw_industry_code) <= 20
        ),
    CONSTRAINT chk_bn_capability_limits_amount
        CHECK (required_amount_krw >= 0),
    CONSTRAINT chk_bn_capability_limits_mapping_status
        CHECK (mapping_status IN ('CURRENT_CODE', 'CURRENT_NAME', 'OFFICIAL_SUCCESSOR', 'AMBIGUOUS', 'UNMAPPED')),
    CONSTRAINT chk_bn_capability_limits_mapping_shape
        CHECK (
            (mapping_status IN ('CURRENT_CODE', 'CURRENT_NAME')
                AND matched_industry_id IS NOT NULL
                AND industry_reference_mapping_id IS NULL)
            OR (mapping_status = 'OFFICIAL_SUCCESSOR'
                AND matched_industry_id IS NOT NULL
                AND industry_reference_mapping_id IS NOT NULL)
            OR (mapping_status IN ('AMBIGUOUS', 'UNMAPPED')
                AND matched_industry_id IS NULL
                AND industry_reference_mapping_id IS NULL)
        ),
    CONSTRAINT chk_bn_capability_limits_lifecycle
        CHECK (
            updated_at >= created_at
            AND (deleted_at IS NULL OR (deleted_at >= created_at AND updated_at >= deleted_at))
        )
);

CREATE UNIQUE INDEX uq_bn_capability_limits_active_position
    ON bid_notice_construction_capability_limits(bid_notice_id, group_no, sequence_no)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_capability_limits_notice_order
    ON bid_notice_construction_capability_limits(bid_notice_id, group_no, sequence_no, id)
    WHERE deleted_at IS NULL;

COMMENT ON TABLE bid_notice_construction_capability_limits IS
    '공고 목록 원문 cnstrtnAbltyEvlAmtList의 current 시공능력평가금액 제한. V8 면허 제한과 물리 FK 없이 병렬 보존한다.';

COMMENT ON COLUMN bid_notice_construction_capability_limits.source_notice_item_index IS
    '기존 bid_notice_source_payload_failures와 같은 0-based 공고 item 위치다.';
COMMENT ON COLUMN bid_notice_construction_capability_limits.group_no IS
    'V8 면허 제한 group_no와 물리 FK 없이 조합 가능한 나라장터 제한 그룹 번호다.';
COMMENT ON COLUMN bid_notice_construction_capability_limits.sequence_no IS
    '같은 group_no 안에서 원문 등장 순서로 부여한 1-based 순번이다.';
