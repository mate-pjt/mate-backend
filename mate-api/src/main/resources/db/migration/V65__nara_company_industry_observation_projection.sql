-- 나라장터 회사 등록업종 source를 current exact code/name 조회에만 사용한다.
ALTER TABLE industry_reference_mappings
    DROP CONSTRAINT chk_industry_reference_mappings_source_system,
    ADD CONSTRAINT chk_industry_reference_mappings_source_system
        CHECK (source_system IN ('G2B_REPORT', 'G2B_NOTICE', 'NARA_COMPANY', 'COMMON'));

-- observation과 proposal이 step/run의 교차 연결을 만들지 못하게 composite FK anchor를 둔다.
ALTER TABLE company_profile_enrichment_steps
    ADD CONSTRAINT uq_company_profile_enrichment_steps_id_run UNIQUE (id, run_id);

CREATE TABLE company_industry_observations (
    id BIGSERIAL PRIMARY KEY,
    run_id UUID NOT NULL,
    step_id UUID NOT NULL,
    registration_order INTEGER NOT NULL,
    raw_industry_code VARCHAR(20) NOT NULL,
    raw_industry_name VARCHAR(200),
    representative BOOLEAN NOT NULL,
    normalized_source_name VARCHAR(200),
    resolution_status VARCHAR(20) NOT NULL,
    resolution_kind VARCHAR(30),
    matched_industry_id BIGINT,
    industry_reference_mapping_id BIGINT,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_industry_observations_step_order UNIQUE (step_id, registration_order),
    CONSTRAINT uq_company_industry_observations_identity UNIQUE (id, run_id, step_id),
    CONSTRAINT fk_company_industry_observations_step_run
        FOREIGN KEY (step_id, run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_observations_target
        FOREIGN KEY (matched_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_observations_mapping
        FOREIGN KEY (industry_reference_mapping_id) REFERENCES industry_reference_mappings(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_industry_observations_order
        CHECK (registration_order BETWEEN 1 AND 2000),
    CONSTRAINT chk_company_industry_observations_code
        CHECK (raw_industry_code ~ '^[0-9]{4}$'),
    CONSTRAINT chk_company_industry_observations_text
        CHECK (
            (raw_industry_name IS NULL OR char_length(raw_industry_name) BETWEEN 1 AND 200)
            AND (normalized_source_name IS NULL OR char_length(normalized_source_name) BETWEEN 1 AND 200)
            AND normalized_source_name IS NOT DISTINCT FROM NULLIF(
                translate(
                    raw_industry_name,
                    E'ABCDEFGHIJKLMNOPQRSTUVWXYZㆍ·・. \t\n\v\f\r',
                    'abcdefghijklmnopqrstuvwxyz'
                ),
                ''
            )
        ),
    CONSTRAINT chk_company_industry_observations_resolution
        CHECK (
            (
                resolution_status = 'RESOLVED'
                AND resolution_kind IN ('CURRENT_CODE', 'CURRENT_NAME')
                AND matched_industry_id IS NOT NULL
                AND industry_reference_mapping_id IS NULL
            )
            OR
            (
                resolution_status IN ('AMBIGUOUS', 'UNMAPPED')
                AND resolution_kind IS NULL
                AND matched_industry_id IS NULL
                AND industry_reference_mapping_id IS NULL
            )
        ),
    CONSTRAINT chk_company_industry_observations_lifecycle CHECK (created_at >= observed_at)
);

CREATE INDEX idx_company_industry_observations_run_step
    ON company_industry_observations(run_id, step_id, registration_order);

CREATE INDEX idx_company_industry_observations_target
    ON company_industry_observations(matched_industry_id, run_id)
    WHERE matched_industry_id IS NOT NULL;

-- 기존 company_industries row는 USER_CONFIRMED 그대로 두며 NARA 관측 단계에서는 수정하지 않는다.
ALTER TABLE company_industries
    ADD COLUMN source_run_id UUID,
    ADD COLUMN source_step_id UUID,
    ADD COLUMN source_observation_id BIGINT,
    ADD CONSTRAINT uq_company_industries_id_company UNIQUE (id, company_id),
    ADD CONSTRAINT fk_company_industries_source_observation
        FOREIGN KEY (source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_industries_source_shape CHECK (
        (
            value_source = 'USER_CONFIRMED'
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND source_observation_id IS NULL
        )
        OR
        (
            value_source = 'AUTO_INITIAL'
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    );

-- V59 이전 row에는 confirmer나 외부 provenance를 날조하지 않고 현재 상태만 baseline으로 보존한다.
CREATE TABLE company_industry_history (
    id BIGSERIAL PRIMARY KEY,
    company_industry_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    industry_id BIGINT NOT NULL,
    action VARCHAR(30) NOT NULL,
    before_active BOOLEAN,
    after_active BOOLEAN NOT NULL,
    before_primary BOOLEAN,
    after_primary BOOLEAN NOT NULL,
    resulting_version BIGINT NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_run_id UUID,
    source_step_id UUID,
    source_observation_id BIGINT,
    confirmed_by_account_id BIGINT,
    valid_from TIMESTAMPTZ NOT NULL,
    valid_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_history_membership_company
        FOREIGN KEY (company_industry_id, company_id)
        REFERENCES company_industries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_history_industry
        FOREIGN KEY (industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_history_source_observation
        FOREIGN KEY (source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_history_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_industry_history_version UNIQUE (company_industry_id, resulting_version),
    CONSTRAINT chk_company_industry_history_action
        CHECK (action IN ('LEGACY_BASELINE', 'ADD', 'UPDATE', 'REMOVE')),
    CONSTRAINT chk_company_industry_history_version CHECK (resulting_version > 0),
    CONSTRAINT chk_company_industry_history_change_shape CHECK (
        (
            action = 'LEGACY_BASELINE'
            AND before_active IS NULL
            AND before_primary IS NULL
        )
        OR
        (
            action = 'ADD'
            AND before_active = FALSE
            AND before_primary = FALSE
            AND after_active = TRUE
        )
        OR
        (
            action = 'UPDATE'
            AND before_active = TRUE
            AND after_active = TRUE
            AND before_primary IS NOT NULL
        )
        OR
        (
            action = 'REMOVE'
            AND before_active = TRUE
            AND before_primary IS NOT NULL
            AND after_active = FALSE
            AND after_primary = FALSE
        )
    ),
    CONSTRAINT chk_company_industry_history_source_shape CHECK (
        (
            action = 'LEGACY_BASELINE'
            AND value_source = 'USER_CONFIRMED'
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            action <> 'LEGACY_BASELINE'
            AND (
                (
                    value_source = 'USER_CONFIRMED'
                    AND source_run_id IS NULL
                    AND source_step_id IS NULL
                    AND source_observation_id IS NULL
                    AND confirmed_by_account_id IS NOT NULL
                )
                OR
                (
                    value_source = 'AUTO_INITIAL'
                    AND source_run_id IS NOT NULL
                    AND source_step_id IS NOT NULL
                    AND source_observation_id IS NOT NULL
                    AND confirmed_by_account_id IS NULL
                )
                OR
                (
                    value_source = 'ADMIN_ACCEPTED_EXTERNAL'
                    AND source_run_id IS NOT NULL
                    AND source_step_id IS NOT NULL
                    AND source_observation_id IS NOT NULL
                    AND confirmed_by_account_id IS NOT NULL
                )
            )
        )
    ),
    CONSTRAINT chk_company_industry_history_period
        CHECK (valid_to IS NULL OR valid_to >= valid_from)
);

INSERT INTO company_industry_history (
    company_industry_id,
    company_id,
    industry_id,
    action,
    before_active,
    after_active,
    before_primary,
    after_primary,
    resulting_version,
    value_source,
    confirmed_by_account_id,
    valid_from,
    valid_to,
    created_at
)
SELECT
    id,
    company_id,
    industry_id,
    'LEGACY_BASELINE',
    NULL,
    deleted_at IS NULL,
    NULL,
    is_primary AND deleted_at IS NULL,
    version,
    'USER_CONFIRMED',
    NULL,
    created_at,
    deleted_at,
    updated_at
FROM company_industries;

CREATE UNIQUE INDEX uq_company_industry_history_open
    ON company_industry_history(company_industry_id)
    WHERE valid_to IS NULL;

CREATE TABLE company_industry_provenances (
    id BIGSERIAL PRIMARY KEY,
    company_industry_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    source_run_id UUID NOT NULL,
    source_step_id UUID NOT NULL,
    source_observation_id BIGINT NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_provenances_membership_company
        FOREIGN KEY (company_industry_id, company_id)
        REFERENCES company_industries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_provenances_source_observation
        FOREIGN KEY (source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_industry_provenances_observation UNIQUE (source_observation_id),
    CONSTRAINT chk_company_industry_provenances_lifecycle CHECK (created_at >= observed_at)
);

-- legacy primary를 읽기 호환 baseline으로만 반영하며 company_industries.is_primary는 변경하지 않는다.
CREATE TABLE company_industry_representative_states (
    company_id BIGINT PRIMARY KEY,
    representative_status VARCHAR(20) NOT NULL,
    selected_company_industry_id BIGINT,
    version BIGINT NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_run_id UUID,
    source_step_id UUID,
    source_observation_id BIGINT,
    confirmed_by_account_id BIGINT,
    confirmed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_representative_state_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_state_selected
        FOREIGN KEY (selected_company_industry_id, company_id)
        REFERENCES company_industries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_state_source_observation
        FOREIGN KEY (source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_state_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_industry_representative_state_status
        CHECK (representative_status IN ('SELECTED', 'NONE', 'UNDETERMINED')),
    CONSTRAINT chk_company_industry_representative_state_selection CHECK (
        (representative_status = 'SELECTED' AND selected_company_industry_id IS NOT NULL)
        OR (representative_status IN ('NONE', 'UNDETERMINED') AND selected_company_industry_id IS NULL)
    ),
    CONSTRAINT chk_company_industry_representative_state_version CHECK (version > 0),
    CONSTRAINT chk_company_industry_representative_state_source_shape CHECK (
        (
            value_source = 'USER_CONFIRMED'
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND source_observation_id IS NULL
        )
        OR
        (
            value_source = 'AUTO_INITIAL'
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    ),
    CONSTRAINT chk_company_industry_representative_state_lifecycle CHECK (updated_at >= created_at)
);

INSERT INTO company_industry_representative_states (
    company_id,
    representative_status,
    selected_company_industry_id,
    version,
    value_source,
    confirmed_by_account_id,
    confirmed_at,
    created_at,
    updated_at
)
SELECT
    company.id,
    CASE WHEN primary_membership.primary_count = 1 THEN 'SELECTED' ELSE 'UNDETERMINED' END,
    CASE WHEN primary_membership.primary_count = 1 THEN primary_membership.single_id ELSE NULL END,
    1,
    'USER_CONFIRMED',
    NULL,
    company.created_at,
    company.created_at,
    company.updated_at
FROM companies company
LEFT JOIN LATERAL (
    SELECT
        count(*) AS primary_count,
        min(company_industry.id) AS single_id
    FROM company_industries company_industry
    WHERE company_industry.company_id = company.id
      AND company_industry.is_primary = TRUE
      AND company_industry.deleted_at IS NULL
) primary_membership ON TRUE;

CREATE TABLE company_industry_representative_history (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    action VARCHAR(30) NOT NULL,
    before_status VARCHAR(20),
    after_status VARCHAR(20) NOT NULL,
    before_selected_company_industry_id BIGINT,
    after_selected_company_industry_id BIGINT,
    resulting_version BIGINT NOT NULL,
    value_source VARCHAR(30) NOT NULL,
    source_run_id UUID,
    source_step_id UUID,
    source_observation_id BIGINT,
    confirmed_by_account_id BIGINT,
    valid_from TIMESTAMPTZ NOT NULL,
    valid_to TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_representative_history_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_history_before
        FOREIGN KEY (before_selected_company_industry_id, company_id)
        REFERENCES company_industries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_history_after
        FOREIGN KEY (after_selected_company_industry_id, company_id)
        REFERENCES company_industries(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_history_source_observation
        FOREIGN KEY (source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_history_confirmer
        FOREIGN KEY (confirmed_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_industry_representative_history_version UNIQUE (company_id, resulting_version),
    CONSTRAINT chk_company_industry_representative_history_action
        CHECK (action IN ('LEGACY_BASELINE', 'UPDATE')),
    CONSTRAINT chk_company_industry_representative_history_status CHECK (
        (before_status IS NULL OR before_status IN ('SELECTED', 'NONE', 'UNDETERMINED'))
        AND after_status IN ('SELECTED', 'NONE', 'UNDETERMINED')
        AND ((before_status = 'SELECTED') = (before_selected_company_industry_id IS NOT NULL))
        AND ((after_status = 'SELECTED') = (after_selected_company_industry_id IS NOT NULL))
    ),
    CONSTRAINT chk_company_industry_representative_history_baseline CHECK (
        (
            action = 'LEGACY_BASELINE'
            AND before_status IS NULL
            AND before_selected_company_industry_id IS NULL
            AND value_source = 'USER_CONFIRMED'
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            action = 'UPDATE'
            AND before_status IS NOT NULL
            AND (
                (
                    value_source = 'USER_CONFIRMED'
                    AND source_run_id IS NULL
                    AND source_step_id IS NULL
                    AND source_observation_id IS NULL
                    AND confirmed_by_account_id IS NOT NULL
                )
                OR
                (
                    value_source = 'AUTO_INITIAL'
                    AND source_run_id IS NOT NULL
                    AND source_step_id IS NOT NULL
                    AND confirmed_by_account_id IS NULL
                )
                OR
                (
                    value_source = 'ADMIN_ACCEPTED_EXTERNAL'
                    AND source_run_id IS NOT NULL
                    AND source_step_id IS NOT NULL
                    AND confirmed_by_account_id IS NOT NULL
                )
            )
        )
    ),
    CONSTRAINT chk_company_industry_representative_history_version CHECK (resulting_version > 0),
    CONSTRAINT chk_company_industry_representative_history_period
        CHECK (valid_to IS NULL OR valid_to >= valid_from)
);

INSERT INTO company_industry_representative_history (
    company_id,
    action,
    before_status,
    after_status,
    before_selected_company_industry_id,
    after_selected_company_industry_id,
    resulting_version,
    value_source,
    confirmed_by_account_id,
    valid_from,
    created_at
)
SELECT
    company_id,
    'LEGACY_BASELINE',
    NULL,
    representative_status,
    NULL,
    selected_company_industry_id,
    version,
    'USER_CONFIRMED',
    NULL,
    created_at,
    updated_at
FROM company_industry_representative_states;

CREATE UNIQUE INDEX uq_company_industry_representative_history_open
    ON company_industry_representative_history(company_id)
    WHERE valid_to IS NULL;

CREATE TABLE company_industry_representative_provenances (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    source_run_id UUID NOT NULL,
    source_step_id UUID NOT NULL,
    selected_source_observation_id BIGINT,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_representative_provenance_state
        FOREIGN KEY (company_id) REFERENCES company_industry_representative_states(company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_provenance_step_run
        FOREIGN KEY (source_step_id, source_run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_representative_provenance_observation
        FOREIGN KEY (selected_source_observation_id, source_run_id, source_step_id)
        REFERENCES company_industry_observations(id, run_id, step_id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_industry_representative_provenance_step UNIQUE (company_id, source_step_id),
    CONSTRAINT chk_company_industry_representative_provenance_lifecycle CHECK (created_at >= observed_at)
);

CREATE TABLE company_industry_projection_states (
    company_id BIGINT PRIMARY KEY,
    source VARCHAR(40) NOT NULL,
    last_run_id UUID NOT NULL,
    last_step_id UUID NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    version BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_industry_projection_state_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_industry_projection_state_step_run
        FOREIGN KEY (last_step_id, last_run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_industry_projection_state_source
        CHECK (source = 'NARA_REGISTERED_INDUSTRIES'),
    CONSTRAINT chk_company_industry_projection_state_version CHECK (version > 0),
    CONSTRAINT chk_company_industry_projection_state_lifecycle CHECK (updated_at >= created_at)
);

-- report snapshot source shape은 유지하면서 NARA enrichment run source를 exact XOR로 추가한다.
ALTER TABLE company_profile_change_proposals
    ADD COLUMN source_type VARCHAR(40) NOT NULL DEFAULT 'G2B_REPORT',
    ADD COLUMN source_run_id UUID,
    ADD COLUMN source_step_id UUID,
    ADD COLUMN baseline_run_id UUID,
    ALTER COLUMN source_snapshot_id DROP NOT NULL,
    DROP CONSTRAINT uq_profile_proposal_company_snapshot,
    ADD CONSTRAINT fk_profile_proposal_source_step_run
        FOREIGN KEY (source_step_id, source_run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_proposal_baseline_run
        FOREIGN KEY (baseline_run_id) REFERENCES company_profile_enrichment_runs(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_profile_proposal_source_shape CHECK (
        (
            source_type = 'G2B_REPORT'
            AND source_snapshot_id IS NOT NULL
            AND source_run_id IS NULL
            AND source_step_id IS NULL
            AND baseline_run_id IS NULL
        )
        OR
        (
            source_type = 'NARA_REGISTERED_INDUSTRIES'
            AND source_snapshot_id IS NULL
            AND baseline_snapshot_id IS NULL
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
        )
    );

CREATE UNIQUE INDEX uq_profile_proposal_company_report_snapshot
    ON company_profile_change_proposals(company_id, source_snapshot_id)
    WHERE source_type = 'G2B_REPORT';

CREATE UNIQUE INDEX uq_profile_proposal_company_nara_run
    ON company_profile_change_proposals(company_id, source_run_id)
    WHERE source_type = 'NARA_REGISTERED_INDUSTRIES';

ALTER TABLE company_profile_change_proposal_items
    ADD COLUMN industry_item_type VARCHAR(30),
    ADD COLUMN industry_id BIGINT,
    ADD COLUMN before_industry_present BOOLEAN,
    ADD COLUMN after_industry_present BOOLEAN,
    ADD COLUMN before_representative_status VARCHAR(20),
    ADD COLUMN after_representative_status VARCHAR(20),
    ADD COLUMN before_representative_industry_id BIGINT,
    ADD COLUMN after_representative_industry_id BIGINT,
    ADD COLUMN source_industry_observation_id BIGINT,
    ADD COLUMN superseded_by_run_id UUID,
    ADD CONSTRAINT fk_profile_item_industry_membership
        FOREIGN KEY (industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_item_before_representative_industry
        FOREIGN KEY (before_representative_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_item_after_representative_industry
        FOREIGN KEY (after_representative_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_item_source_industry_observation
        FOREIGN KEY (source_industry_observation_id) REFERENCES company_industry_observations(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_profile_item_superseding_run
        FOREIGN KEY (superseded_by_run_id) REFERENCES company_profile_enrichment_runs(id) ON DELETE RESTRICT,
    DROP CONSTRAINT chk_profile_item_field_type,
    DROP CONSTRAINT chk_profile_item_typed_shape,
    DROP CONSTRAINT chk_profile_item_lifecycle,
    ADD CONSTRAINT chk_profile_item_field_type
        CHECK (field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION', 'INDUSTRY')),
    ADD CONSTRAINT chk_profile_item_typed_shape CHECK (
        (
            field_type = 'CAPABILITY_AMOUNT'
            AND display_industry_id IS NOT NULL
            AND normalized_source_name IS NOT NULL
            AND char_length(normalized_source_name) BETWEEN 1 AND 300
            AND certification_type IS NULL
            AND before_certification_status IS NULL
            AND after_certification_status IS NULL
            AND source_certification_observation_id IS NULL
            AND industry_item_type IS NULL
            AND industry_id IS NULL
            AND before_industry_present IS NULL
            AND after_industry_present IS NULL
            AND before_representative_status IS NULL
            AND after_representative_status IS NULL
            AND before_representative_industry_id IS NULL
            AND after_representative_industry_id IS NULL
            AND source_industry_observation_id IS NULL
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
            AND industry_item_type IS NULL
            AND industry_id IS NULL
            AND before_industry_present IS NULL
            AND after_industry_present IS NULL
            AND before_representative_status IS NULL
            AND after_representative_status IS NULL
            AND before_representative_industry_id IS NULL
            AND after_representative_industry_id IS NULL
            AND source_industry_observation_id IS NULL
            AND (
                (action = 'ADD' AND before_certification_status IS NULL AND after_certification_status IS NOT NULL)
                OR (action = 'UPDATE' AND before_certification_status IS NOT NULL AND after_certification_status IS NOT NULL)
                OR (action = 'REMOVE' AND before_certification_status IS NOT NULL AND after_certification_status IS NULL)
            )
        )
        OR
        (
            field_type = 'INDUSTRY'
            AND industry_item_type = 'MEMBERSHIP'
            AND industry_id IS NOT NULL
            AND display_industry_id IS NULL
            AND normalized_source_name IS NULL
            AND certification_type IS NULL
            AND before_amount_krw IS NULL
            AND after_amount_krw IS NULL
            AND before_representative_license IS NULL
            AND after_representative_license IS NULL
            AND before_certification_status IS NULL
            AND after_certification_status IS NULL
            AND source_capability_observation_id IS NULL
            AND source_certification_observation_id IS NULL
            AND before_representative_status IS NULL
            AND after_representative_status IS NULL
            AND before_representative_industry_id IS NULL
            AND after_representative_industry_id IS NULL
            AND (
                (
                    action = 'ADD'
                    AND before_industry_present = FALSE
                    AND after_industry_present = TRUE
                    AND source_industry_observation_id IS NOT NULL
                )
                OR
                (
                    action = 'REMOVE'
                    AND before_industry_present = TRUE
                    AND after_industry_present = FALSE
                    AND source_industry_observation_id IS NULL
                )
            )
        )
        OR
        (
            field_type = 'INDUSTRY'
            AND industry_item_type = 'REPRESENTATIVE_STATE'
            AND action = 'UPDATE'
            AND industry_id IS NULL
            AND display_industry_id IS NULL
            AND normalized_source_name IS NULL
            AND certification_type IS NULL
            AND before_amount_krw IS NULL
            AND after_amount_krw IS NULL
            AND before_representative_license IS NULL
            AND after_representative_license IS NULL
            AND before_certification_status IS NULL
            AND after_certification_status IS NULL
            AND source_capability_observation_id IS NULL
            AND source_certification_observation_id IS NULL
            AND before_industry_present IS NULL
            AND after_industry_present IS NULL
            AND before_representative_status IN ('SELECTED', 'NONE', 'UNDETERMINED')
            AND after_representative_status IN ('SELECTED', 'NONE')
            AND ((before_representative_status = 'SELECTED') = (before_representative_industry_id IS NOT NULL))
            AND ((after_representative_status = 'SELECTED') = (after_representative_industry_id IS NOT NULL))
            AND ((after_representative_status = 'SELECTED') = (source_industry_observation_id IS NOT NULL))
        )
    ),
    ADD CONSTRAINT chk_profile_item_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                status = 'PENDING'
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
            )
            OR
            (
                status IN ('ACCEPTED', 'REJECTED')
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND decided_by_account_id IS NOT NULL
                AND decided_at IS NOT NULL
            )
            OR
            (
                status = 'SUPERSEDED'
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND (
                    (
                        field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION')
                        AND superseded_by_snapshot_id IS NOT NULL
                        AND superseded_by_run_id IS NULL
                    )
                    OR
                    (
                        field_type = 'INDUSTRY'
                        AND superseded_by_snapshot_id IS NULL
                        AND superseded_by_run_id IS NOT NULL
                    )
                )
            )
        )
    );

CREATE INDEX idx_profile_items_pending_report_scope
    ON company_profile_change_proposal_items(company_id, id)
    WHERE status = 'PENDING' AND field_type IN ('CAPABILITY_AMOUNT', 'PUBLIC_CERTIFICATION');

CREATE INDEX idx_profile_items_pending_industry_scope
    ON company_profile_change_proposal_items(company_id, id)
    WHERE status = 'PENDING' AND field_type = 'INDUSTRY';
