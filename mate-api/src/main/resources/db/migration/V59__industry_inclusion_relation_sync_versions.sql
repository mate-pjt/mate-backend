-- V59 이전 empty whole-set은 관계 row만으로 복원할 수 없으므로 기존 payload id 경계를 영속화한다.
CREATE TABLE industry_inclusion_relation_sync_state (
    singleton_id SMALLINT NOT NULL,
    pre_marker_payload_id_cutoff BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_iirss PRIMARY KEY (singleton_id),
    CONSTRAINT chk_iirss_singleton CHECK (singleton_id = 1),
    CONSTRAINT chk_iirss_payload_cutoff_non_negative CHECK (pre_marker_payload_id_cutoff >= 0)
);

INSERT INTO industry_inclusion_relation_sync_state (
    singleton_id,
    pre_marker_payload_id_cutoff
)
SELECT
    1,
    COALESCE(MAX(id), 0)
FROM industry_source_payloads;

CREATE OR REPLACE FUNCTION prevent_industry_inclusion_relation_sync_state_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'industry_inclusion_relation_sync_state is immutable; % is not allowed', TG_OP
        USING ERRCODE = '55000';
END
$$;

CREATE TRIGGER trg_prevent_iir_sync_state_mutation
    BEFORE UPDATE OR DELETE ON industry_inclusion_relation_sync_state
    FOR EACH ROW
    EXECUTE FUNCTION prevent_industry_inclusion_relation_sync_state_mutation();

-- 관계가 0건인 신규 원문도 기준 업종별 whole-set 적용 이력을 남겨 정확한 replay를 판별한다.
CREATE TABLE industry_inclusion_relation_sync_versions (
    source_industry_id BIGINT NOT NULL,
    source_payload_id BIGINT NOT NULL,
    relation_count INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_iirsv PRIMARY KEY (source_industry_id, source_payload_id),
    CONSTRAINT fk_iirsv_source_industry FOREIGN KEY (source_industry_id) REFERENCES industries(id),
    CONSTRAINT fk_iirsv_source_payload FOREIGN KEY (source_payload_id) REFERENCES industry_source_payloads(id),
    CONSTRAINT chk_iirsv_relation_count_non_negative CHECK (relation_count >= 0)
);

CREATE INDEX idx_iirsv_source_payload_id
    ON industry_inclusion_relation_sync_versions(source_payload_id);

INSERT INTO industry_inclusion_relation_sync_versions (
    source_industry_id,
    source_payload_id,
    relation_count,
    created_at,
    updated_at
)
SELECT
    source_industry_id,
    source_payload_id,
    COUNT(*)::INTEGER,
    MIN(created_at),
    MAX(updated_at)
FROM industry_inclusion_relations
GROUP BY source_industry_id, source_payload_id;
