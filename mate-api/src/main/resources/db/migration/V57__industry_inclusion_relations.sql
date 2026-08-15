-- 나라장터 업종 마스터 inclsnLcns의 기준 업종별 허용 관계를 구조화한다.
-- included_license_text 원문은 industries에 계속 보존하고, 이 테이블은 현재 관계 집합과 그 근거 원문을 추적한다.
CREATE TABLE industry_inclusion_relations (
    id BIGSERIAL PRIMARY KEY,
    source_industry_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    sequence_no INTEGER NOT NULL,
    included_industry_code VARCHAR(20) NOT NULL,
    included_industry_name VARCHAR(200) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_iir_source_industry FOREIGN KEY (source_industry_id) REFERENCES industries(id),
    CONSTRAINT fk_iir_source_payload FOREIGN KEY (source_payload_id) REFERENCES industry_source_payloads(id),
    CONSTRAINT chk_iir_sequence_positive CHECK (sequence_no > 0),
    CONSTRAINT chk_iir_included_code_not_blank CHECK (btrim(included_industry_code) <> ''),
    CONSTRAINT chk_iir_included_name_not_blank CHECK (btrim(included_industry_name) <> '')
);

CREATE UNIQUE INDEX uq_iir_active_source_included_code
    ON industry_inclusion_relations(source_industry_id, included_industry_code)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_iir_source_industry_id
    ON industry_inclusion_relations(source_industry_id);

CREATE INDEX idx_iir_source_payload_id
    ON industry_inclusion_relations(source_payload_id);

CREATE INDEX idx_iir_included_industry_code
    ON industry_inclusion_relations(included_industry_code)
    WHERE deleted_at IS NULL;
