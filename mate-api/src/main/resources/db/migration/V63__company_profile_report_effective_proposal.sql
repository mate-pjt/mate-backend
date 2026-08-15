-- 기존 회사 업종은 사용자가 확정한 값으로 보존하고 report capability로 자동 생성하지 않는다.
ALTER TABLE company_industries
    ADD COLUMN value_source VARCHAR(30) NOT NULL DEFAULT 'USER_CONFIRMED',
    ADD COLUMN confirmed_by_account_id BIGINT,
    ADD COLUMN confirmed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT fk_company_industries_confirmed_by
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_industries_value_source
        CHECK (value_source IN ('USER_CONFIRMED', 'AUTO_INITIAL', 'ADMIN_ACCEPTED_EXTERNAL')),
    ADD CONSTRAINT chk_company_industries_version CHECK (version > 0);

UPDATE company_industries
SET value_source = 'USER_CONFIRMED',
    confirmed_at = created_at,
    version = 1;

-- 중복 active row는 primary를 먼저, 그 다음 오래된 ID를 keeper로 남기며 나머지는 복구 가능한 이력으로 보존한다.
WITH ranked AS (
    SELECT id,
           row_number() OVER (
               PARTITION BY company_id, industry_id
               ORDER BY is_primary DESC, id ASC
           ) AS row_rank
    FROM company_industries
    WHERE deleted_at IS NULL
)
UPDATE company_industries company_industry
SET deleted_at = CURRENT_TIMESTAMP,
    updated_at = CURRENT_TIMESTAMP
FROM ranked
WHERE company_industry.id = ranked.id
  AND ranked.row_rank > 1;

CREATE UNIQUE INDEX uq_company_industries_active_pair
    ON company_industries(company_id, industry_id)
    WHERE deleted_at IS NULL;

-- stable aggregate는 REMOVE 후에도 row와 provenance를 유지한다.
CREATE TABLE company_construction_capability_entries (
    id UUID PRIMARY KEY,
    company_id BIGINT NOT NULL,
    display_industry_id BIGINT NOT NULL,
    normalized_source_name VARCHAR(300) NOT NULL,
    assessment_subject_name VARCHAR(200) NOT NULL,
    amount_krw NUMERIC(20, 0) NOT NULL,
    assessment_year SMALLINT,
    representative_license BOOLEAN,
    source_snapshot_date DATE,
    value_source VARCHAR(30) NOT NULL,
    source_snapshot_id UUID,
    source_observation_id BIGINT,
    version BIGINT NOT NULL,
    is_active BOOLEAN NOT NULL,
    confirmed_by_account_id BIGINT,
    confirmed_at TIMESTAMPTZ NOT NULL,
    deactivated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_capability_entry_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_entry_industry
        FOREIGN KEY (display_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_entry_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_entry_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_capability_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_entry_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_capability_entry_identity
        UNIQUE (company_id, display_industry_id, normalized_source_name),
    CONSTRAINT uq_capability_entry_id_company UNIQUE (id, company_id),
    CONSTRAINT chk_capability_entry_text CHECK (
        char_length(normalized_source_name) BETWEEN 1 AND 300
        AND char_length(assessment_subject_name) BETWEEN 1 AND 200
    ),
    CONSTRAINT chk_capability_entry_amount CHECK (amount_krw >= 0),
    CONSTRAINT chk_capability_entry_year CHECK (assessment_year IS NULL OR assessment_year BETWEEN 1900 AND 2200),
    CONSTRAINT chk_capability_entry_value_source
        CHECK (value_source IN ('AUTO_INITIAL', 'ADMIN_ACCEPTED_EXTERNAL', 'ADMIN_MANUAL')),
    CONSTRAINT chk_capability_entry_version CHECK (version > 0),
    CONSTRAINT chk_capability_entry_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND source_snapshot_date IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    ),
    CONSTRAINT chk_capability_entry_lifecycle CHECK (
        updated_at >= created_at
        AND confirmed_at >= created_at
        AND (
            (is_active = TRUE AND deactivated_at IS NULL)
            OR
            (is_active = FALSE AND deactivated_at IS NOT NULL AND deactivated_at >= confirmed_at)
        )
    )
);

CREATE INDEX idx_capability_entries_company_active
    ON company_construction_capability_entries(company_id, display_industry_id, normalized_source_name)
    WHERE is_active = TRUE;

CREATE TABLE company_construction_capability_entry_history (
    id BIGSERIAL PRIMARY KEY,
    capability_entry_id UUID NOT NULL,
    company_id BIGINT NOT NULL,
    display_industry_id BIGINT NOT NULL,
    normalized_source_name VARCHAR(300) NOT NULL,
    action VARCHAR(10) NOT NULL,
    before_amount_krw NUMERIC(20, 0),
    after_amount_krw NUMERIC(20, 0),
    before_representative_license BOOLEAN,
    after_representative_license BOOLEAN,
    before_assessment_year SMALLINT,
    after_assessment_year SMALLINT,
    resulting_version BIGINT NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_snapshot_id UUID,
    source_observation_id BIGINT,
    confirmed_by_account_id BIGINT,
    valid_from TIMESTAMPTZ NOT NULL,
    valid_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_capability_history_entry_company
        FOREIGN KEY (capability_entry_id, company_id)
        REFERENCES company_construction_capability_entries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_history_industry
        FOREIGN KEY (display_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_history_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_history_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_capability_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_history_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_capability_history_version UNIQUE (capability_entry_id, resulting_version),
    CONSTRAINT uq_capability_history_id_entry UNIQUE (id, capability_entry_id),
    CONSTRAINT chk_capability_history_action CHECK (action IN ('ADD', 'UPDATE', 'REMOVE')),
    CONSTRAINT chk_capability_history_text CHECK (char_length(normalized_source_name) BETWEEN 1 AND 300),
    CONSTRAINT chk_capability_history_amount CHECK (
        (before_amount_krw IS NULL OR before_amount_krw >= 0)
        AND (after_amount_krw IS NULL OR after_amount_krw >= 0)
    ),
    CONSTRAINT chk_capability_history_shape CHECK (
        (action = 'ADD' AND before_amount_krw IS NULL AND after_amount_krw IS NOT NULL)
        OR (action = 'UPDATE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NOT NULL)
        OR (action = 'REMOVE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NULL)
    ),
    CONSTRAINT chk_capability_history_version CHECK (resulting_version > 0),
    CONSTRAINT chk_capability_history_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    ),
    CONSTRAINT chk_capability_history_period CHECK (valid_to IS NULL OR valid_to >= valid_from)
);

CREATE UNIQUE INDEX uq_capability_history_open_version
    ON company_construction_capability_entry_history(capability_entry_id)
    WHERE valid_to IS NULL;

CREATE TABLE company_construction_capability_provenances (
    id BIGSERIAL PRIMARY KEY,
    capability_entry_id UUID NOT NULL,
    capability_history_id BIGINT NOT NULL,
    source_snapshot_id UUID NOT NULL,
    source_observation_id BIGINT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_capability_provenance_entry
        FOREIGN KEY (capability_entry_id) REFERENCES company_construction_capability_entries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_provenance_history
        FOREIGN KEY (capability_history_id, capability_entry_id)
        REFERENCES company_construction_capability_entry_history(id, capability_entry_id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_provenance_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_capability_provenance_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_capability_observations(id) ON DELETE RESTRICT,
    CONSTRAINT uq_capability_provenance_observation UNIQUE (source_observation_id)
);

CREATE TABLE company_public_certification_values (
    id UUID PRIMARY KEY,
    company_id BIGINT NOT NULL,
    certification_type VARCHAR(30) NOT NULL,
    certification_status VARCHAR(10) NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_snapshot_id UUID,
    source_observation_id BIGINT,
    source_snapshot_date DATE,
    version BIGINT NOT NULL,
    is_active BOOLEAN NOT NULL,
    confirmed_by_account_id BIGINT,
    confirmed_at TIMESTAMPTZ NOT NULL,
    deactivated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_certification_value_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_value_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_value_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_certification_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_value_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_certification_value_identity UNIQUE (company_id, certification_type),
    CONSTRAINT uq_certification_value_id_company UNIQUE (id, company_id),
    CONSTRAINT chk_certification_value_type
        CHECK (certification_type IN ('WOMEN_OWNED', 'DISABLED_OWNED', 'SOCIAL_ENTERPRISE')),
    CONSTRAINT chk_certification_value_status CHECK (certification_status IN ('YES', 'NO', 'UNKNOWN')),
    CONSTRAINT chk_certification_value_source
        CHECK (value_source IN ('AUTO_INITIAL', 'ADMIN_ACCEPTED_EXTERNAL', 'ADMIN_MANUAL')),
    CONSTRAINT chk_certification_value_version CHECK (version > 0),
    CONSTRAINT chk_certification_value_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND source_snapshot_date IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    ),
    CONSTRAINT chk_certification_value_lifecycle CHECK (
        updated_at >= created_at
        AND confirmed_at >= created_at
        AND (
            (is_active = TRUE AND deactivated_at IS NULL)
            OR
            (is_active = FALSE AND deactivated_at IS NOT NULL AND deactivated_at >= confirmed_at)
        )
    )
);

CREATE TABLE company_public_certification_value_history (
    id BIGSERIAL PRIMARY KEY,
    certification_value_id UUID NOT NULL,
    company_id BIGINT NOT NULL,
    certification_type VARCHAR(30) NOT NULL,
    action VARCHAR(10) NOT NULL,
    before_status VARCHAR(10),
    after_status VARCHAR(10),
    resulting_version BIGINT NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_snapshot_id UUID,
    source_observation_id BIGINT,
    confirmed_by_account_id BIGINT,
    valid_from TIMESTAMPTZ NOT NULL,
    valid_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_certification_history_value_company
        FOREIGN KEY (certification_value_id, company_id)
        REFERENCES company_public_certification_values(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_history_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_history_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_certification_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_history_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_certification_history_version UNIQUE (certification_value_id, resulting_version),
    CONSTRAINT uq_certification_history_id_value UNIQUE (id, certification_value_id),
    CONSTRAINT chk_certification_history_type
        CHECK (certification_type IN ('WOMEN_OWNED', 'DISABLED_OWNED', 'SOCIAL_ENTERPRISE')),
    CONSTRAINT chk_certification_history_action CHECK (action IN ('ADD', 'UPDATE', 'REMOVE')),
    CONSTRAINT chk_certification_history_status CHECK (
        (before_status IS NULL OR before_status IN ('YES', 'NO', 'UNKNOWN'))
        AND (after_status IS NULL OR after_status IN ('YES', 'NO', 'UNKNOWN'))
    ),
    CONSTRAINT chk_certification_history_shape CHECK (
        (action = 'ADD' AND before_status IS NULL AND after_status IS NOT NULL)
        OR (action = 'UPDATE' AND before_status IS NOT NULL AND after_status IS NOT NULL)
        OR (action = 'REMOVE' AND before_status IS NOT NULL AND after_status IS NULL)
    ),
    CONSTRAINT chk_certification_history_version CHECK (resulting_version > 0),
    CONSTRAINT chk_certification_history_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    ),
    CONSTRAINT chk_certification_history_period CHECK (valid_to IS NULL OR valid_to >= valid_from)
);

CREATE UNIQUE INDEX uq_certification_history_open_version
    ON company_public_certification_value_history(certification_value_id)
    WHERE valid_to IS NULL;

CREATE TABLE company_public_certification_provenances (
    id BIGSERIAL PRIMARY KEY,
    certification_value_id UUID NOT NULL,
    certification_history_id BIGINT NOT NULL,
    source_snapshot_id UUID NOT NULL,
    source_observation_id BIGINT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_certification_provenance_value
        FOREIGN KEY (certification_value_id) REFERENCES company_public_certification_values(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_provenance_history
        FOREIGN KEY (certification_history_id, certification_value_id)
        REFERENCES company_public_certification_value_history(id, certification_value_id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_provenance_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_certification_provenance_observation
        FOREIGN KEY (source_observation_id) REFERENCES procurement_company_certification_observations(id) ON DELETE RESTRICT,
    CONSTRAINT uq_certification_provenance_observation UNIQUE (source_observation_id)
);

CREATE TABLE company_profile_report_projection_states (
    company_id BIGINT NOT NULL,
    source VARCHAR(30) NOT NULL,
    last_snapshot_id UUID NOT NULL,
    last_snapshot_date DATE NOT NULL,
    last_snapshot_processed_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (company_id, source),
    CONSTRAINT fk_profile_projection_state_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_projection_state_snapshot
        FOREIGN KEY (last_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT chk_profile_projection_state_source CHECK (source = 'G2B_REPORT'),
    CONSTRAINT chk_profile_projection_state_version CHECK (version > 0),
    CONSTRAINT chk_profile_projection_state_lifecycle CHECK (updated_at >= created_at)
);

CREATE TABLE company_profile_change_proposals (
    id UUID PRIMARY KEY,
    company_id BIGINT NOT NULL,
    source_snapshot_id UUID NOT NULL,
    baseline_snapshot_id UUID,
    status VARCHAR(30) NOT NULL,
    version BIGINT NOT NULL,
    detected_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_profile_proposal_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_proposal_source_snapshot
        FOREIGN KEY (source_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_proposal_baseline_snapshot
        FOREIGN KEY (baseline_snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT uq_profile_proposal_company_snapshot UNIQUE (company_id, source_snapshot_id),
    CONSTRAINT uq_profile_proposal_id_company UNIQUE (id, company_id),
    CONSTRAINT chk_profile_proposal_status
        CHECK (status IN ('PENDING', 'PARTIALLY_DECIDED', 'DECIDED', 'SUPERSEDED')),
    CONSTRAINT chk_profile_proposal_version CHECK (version > 0),
    CONSTRAINT chk_profile_proposal_lifecycle CHECK (updated_at >= created_at AND detected_at >= created_at)
);

CREATE TABLE company_profile_change_proposal_items (
    id UUID PRIMARY KEY,
    proposal_id UUID NOT NULL,
    company_id BIGINT NOT NULL,
    field_type VARCHAR(30) NOT NULL,
    action VARCHAR(10) NOT NULL,
    target_key CHAR(64) NOT NULL,
    display_industry_id BIGINT,
    normalized_source_name VARCHAR(300),
    certification_type VARCHAR(30),
    before_amount_krw NUMERIC(20, 0),
    after_amount_krw NUMERIC(20, 0),
    before_representative_license BOOLEAN,
    after_representative_license BOOLEAN,
    before_certification_status VARCHAR(10),
    after_certification_status VARCHAR(10),
    expected_target_version BIGINT NOT NULL,
    source_capability_observation_id BIGINT,
    source_certification_observation_id BIGINT,
    before_value JSONB,
    after_value JSONB,
    status VARCHAR(20) NOT NULL,
    superseded_by_snapshot_id UUID,
    decided_by_account_id BIGINT,
    decided_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_profile_item_proposal_company
        FOREIGN KEY (proposal_id, company_id)
        REFERENCES company_profile_change_proposals(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_item_industry
        FOREIGN KEY (display_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_item_capability_observation
        FOREIGN KEY (source_capability_observation_id)
        REFERENCES procurement_company_capability_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_item_certification_observation
        FOREIGN KEY (source_certification_observation_id)
        REFERENCES procurement_company_certification_observations(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_item_superseding_snapshot
        FOREIGN KEY (superseded_by_snapshot_id)
        REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT fk_profile_item_decider
        FOREIGN KEY (decided_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_profile_item_field_type
        CHECK (field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION')),
    CONSTRAINT chk_profile_item_action CHECK (action IN ('ADD', 'UPDATE', 'REMOVE')),
    CONSTRAINT chk_profile_item_target_key CHECK (target_key ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_profile_item_expected_version CHECK (expected_target_version >= 0),
    CONSTRAINT chk_profile_item_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'SUPERSEDED')),
    CONSTRAINT chk_profile_item_typed_shape CHECK (
        (
            field_type = 'CAPABILITY_AMOUNT'
            AND display_industry_id IS NOT NULL
            AND normalized_source_name IS NOT NULL
            AND char_length(normalized_source_name) BETWEEN 1 AND 300
            AND certification_type IS NULL
            AND before_certification_status IS NULL
            AND after_certification_status IS NULL
            AND source_certification_observation_id IS NULL
            AND (
                (action = 'ADD' AND before_amount_krw IS NULL AND after_amount_krw IS NOT NULL)
                OR (action = 'UPDATE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NOT NULL)
                OR (action = 'REMOVE' AND before_amount_krw IS NOT NULL AND after_amount_krw IS NULL)
            )
        )
        OR
        (
            field_type = 'PUBLIC_CERTIFICATION'
            AND display_industry_id IS NULL
            AND normalized_source_name IS NULL
            AND certification_type IN ('WOMEN_OWNED', 'DISABLED_OWNED', 'SOCIAL_ENTERPRISE')
            AND before_amount_krw IS NULL
            AND after_amount_krw IS NULL
            AND before_representative_license IS NULL
            AND after_representative_license IS NULL
            AND source_capability_observation_id IS NULL
            AND (
                (action = 'ADD' AND before_certification_status IS NULL AND after_certification_status IS NOT NULL)
                OR (action = 'UPDATE' AND before_certification_status IS NOT NULL AND after_certification_status IS NOT NULL)
                OR (action = 'REMOVE' AND before_certification_status IS NOT NULL AND after_certification_status IS NULL)
            )
        )
    ),
    CONSTRAINT chk_profile_item_typed_values CHECK (
        (before_amount_krw IS NULL OR before_amount_krw >= 0)
        AND (after_amount_krw IS NULL OR after_amount_krw >= 0)
        AND (before_certification_status IS NULL OR before_certification_status IN ('YES', 'NO', 'UNKNOWN'))
        AND (after_certification_status IS NULL OR after_certification_status IN ('YES', 'NO', 'UNKNOWN'))
    ),
    CONSTRAINT chk_profile_item_display_json CHECK (
        (before_value IS NULL OR jsonb_typeof(before_value) = 'object')
        AND (after_value IS NULL OR jsonb_typeof(after_value) = 'object')
        AND (before_value IS NULL OR octet_length(before_value::TEXT) <= 4096)
        AND (after_value IS NULL OR octet_length(after_value::TEXT) <= 4096)
        AND (action <> 'ADD' OR before_value IS NULL)
        AND (action <> 'REMOVE' OR after_value IS NULL)
    ),
    CONSTRAINT chk_profile_item_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                status = 'PENDING'
                AND superseded_by_snapshot_id IS NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
            )
            OR
            (
                status IN ('ACCEPTED', 'REJECTED')
                AND superseded_by_snapshot_id IS NULL
                AND decided_by_account_id IS NOT NULL
                AND decided_at IS NOT NULL
            )
            OR
            (
                status = 'SUPERSEDED'
                AND superseded_by_snapshot_id IS NOT NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
            )
        )
    )
);

CREATE UNIQUE INDEX uq_profile_items_active_pending_target
    ON company_profile_change_proposal_items(company_id, field_type, target_key)
    WHERE status = 'PENDING';

CREATE INDEX idx_profile_items_proposal_status
    ON company_profile_change_proposal_items(proposal_id, status, id);
