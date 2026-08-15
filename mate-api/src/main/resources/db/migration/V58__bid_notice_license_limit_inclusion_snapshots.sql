-- 면허제한을 처리할 당시의 공식 업종 포함 관계를 보존한다.
-- V57 관계 id와 원문 id의 조합을 DB에서 검증하여 서로 다른 관계 버전이 섞이지 않게 한다.
ALTER TABLE industry_inclusion_relations
    ADD CONSTRAINT uq_iir_id_source_payload UNIQUE (id, source_payload_id);

CREATE TABLE bid_notice_license_limit_inclusion_snapshots (
    id BIGSERIAL PRIMARY KEY,
    requirement_id BIGINT NOT NULL,
    industry_inclusion_relation_id BIGINT NOT NULL,
    industry_source_payload_id BIGINT NOT NULL,
    industry_id BIGINT,
    industry_code VARCHAR(20) NOT NULL,
    industry_name VARCHAR(200) NOT NULL,
    reference_status VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bll_is_requirement
        FOREIGN KEY (requirement_id) REFERENCES bid_notice_license_limit_requirements(id),
    CONSTRAINT fk_bll_is_relation_source
        FOREIGN KEY (industry_inclusion_relation_id, industry_source_payload_id)
        REFERENCES industry_inclusion_relations(id, source_payload_id),
    CONSTRAINT fk_bll_is_industry
        FOREIGN KEY (industry_id) REFERENCES industries(id),
    CONSTRAINT chk_bll_is_code_not_blank CHECK (btrim(industry_code) <> ''),
    CONSTRAINT chk_bll_is_name_not_blank CHECK (btrim(industry_name) <> ''),
    CONSTRAINT chk_bll_is_reference_status CHECK (reference_status IN ('ACTIVE', 'LEGACY_COMPATIBLE')),
    CONSTRAINT chk_bll_is_reference_mapping CHECK (
        (reference_status = 'ACTIVE' AND industry_id IS NOT NULL)
        OR (reference_status = 'LEGACY_COMPATIBLE' AND industry_id IS NULL)
    )
);

CREATE UNIQUE INDEX uq_bll_is_active_requirement_code
    ON bid_notice_license_limit_inclusion_snapshots(requirement_id, industry_code)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bll_is_requirement_id
    ON bid_notice_license_limit_inclusion_snapshots(requirement_id);

CREATE INDEX idx_bll_is_relation_source
    ON bid_notice_license_limit_inclusion_snapshots(industry_inclusion_relation_id, industry_source_payload_id);

CREATE INDEX idx_bll_is_industry_code
    ON bid_notice_license_limit_inclusion_snapshots(industry_code)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bll_is_industry_id
    ON bid_notice_license_limit_inclusion_snapshots(industry_id)
    WHERE deleted_at IS NULL;
