-- Proposal item의 공개 optimistic-lock token과 결정 조회 경계를 추가한다.
ALTER TABLE company_profile_change_proposal_items
    ADD COLUMN version BIGINT NOT NULL DEFAULT 1,
    ADD CONSTRAINT chk_profile_item_version CHECK (version > 0);

CREATE INDEX idx_profile_proposals_company_status_detected
    ON company_profile_change_proposals(company_id, status, detected_at DESC, id DESC);

-- 보고서 부재 REMOVE는 snapshot 자체가 근거이며 존재하지 않는 observation을 만들지 않는다.
ALTER TABLE company_construction_capability_entries
    DROP CONSTRAINT chk_capability_entry_source_shape,
    ADD CONSTRAINT chk_capability_entry_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND is_active = TRUE
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (is_active = TRUE AND source_observation_id IS NOT NULL)
                OR (is_active = FALSE AND source_observation_id IS NULL)
            )
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND source_snapshot_date IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    );

ALTER TABLE company_construction_capability_entry_history
    DROP CONSTRAINT chk_capability_history_source_shape,
    ADD CONSTRAINT chk_capability_history_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND action = 'ADD'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (action IN ('ADD', 'UPDATE') AND source_observation_id IS NOT NULL)
                OR (action = 'REMOVE' AND source_observation_id IS NULL)
            )
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    );

ALTER TABLE company_public_certification_values
    DROP CONSTRAINT chk_certification_value_source_shape,
    ADD CONSTRAINT chk_certification_value_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND is_active = TRUE
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND source_snapshot_date IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (is_active = TRUE AND source_observation_id IS NOT NULL)
                OR (is_active = FALSE AND source_observation_id IS NULL)
            )
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND source_snapshot_date IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    );

ALTER TABLE company_public_certification_value_history
    DROP CONSTRAINT chk_certification_history_source_shape,
    ADD CONSTRAINT chk_certification_history_source_shape CHECK (
        (
            value_source = 'AUTO_INITIAL'
            AND action = 'ADD'
            AND source_snapshot_id IS NOT NULL
            AND source_observation_id IS NOT NULL
            AND confirmed_by_account_id IS NULL
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_snapshot_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (action IN ('ADD', 'UPDATE') AND source_observation_id IS NOT NULL)
                OR (action = 'REMOVE' AND source_observation_id IS NULL)
            )
        )
        OR
        (
            value_source = 'ADMIN_MANUAL'
            AND source_snapshot_id IS NULL
            AND source_observation_id IS NULL
            AND confirmed_by_account_id IS NOT NULL
        )
    );

-- NARA 부재 REMOVE도 run/step이 근거이며 observation은 존재할 수 없다.
ALTER TABLE company_industries
    DROP CONSTRAINT chk_company_industries_source_shape,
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
            AND deleted_at IS NULL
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
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (deleted_at IS NULL AND source_observation_id IS NOT NULL)
                OR (deleted_at IS NOT NULL AND source_observation_id IS NULL)
            )
        )
    );

ALTER TABLE company_industry_history
    DROP CONSTRAINT chk_company_industry_history_source_shape,
    ADD CONSTRAINT chk_company_industry_history_source_shape CHECK (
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
                    AND action = 'ADD'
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
                    AND confirmed_by_account_id IS NOT NULL
                    AND (
                        (action IN ('ADD', 'UPDATE') AND source_observation_id IS NOT NULL)
                        OR (action = 'REMOVE' AND source_observation_id IS NULL)
                    )
                )
            )
        )
    );

ALTER TABLE company_industry_representative_states
    DROP CONSTRAINT chk_company_industry_representative_state_source_shape,
    ADD CONSTRAINT chk_company_industry_representative_state_source_shape CHECK (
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
            AND (
                (representative_status = 'SELECTED' AND source_observation_id IS NOT NULL)
                OR (representative_status = 'NONE' AND source_observation_id IS NULL)
            )
        )
        OR
        (
            value_source = 'ADMIN_ACCEPTED_EXTERNAL'
            AND source_run_id IS NOT NULL
            AND source_step_id IS NOT NULL
            AND confirmed_by_account_id IS NOT NULL
            AND (
                (representative_status = 'SELECTED' AND source_observation_id IS NOT NULL)
                OR (representative_status = 'NONE' AND source_observation_id IS NULL)
            )
        )
    );

ALTER TABLE company_industry_representative_history
    DROP CONSTRAINT chk_company_industry_representative_history_baseline,
    ADD CONSTRAINT chk_company_industry_representative_history_baseline CHECK (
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
                    AND (
                        (after_status = 'SELECTED' AND source_observation_id IS NOT NULL)
                        OR (after_status = 'NONE' AND source_observation_id IS NULL)
                    )
                )
                OR
                (
                    value_source = 'ADMIN_ACCEPTED_EXTERNAL'
                    AND source_run_id IS NOT NULL
                    AND source_step_id IS NOT NULL
                    AND confirmed_by_account_id IS NOT NULL
                    AND (
                        (after_status = 'SELECTED' AND source_observation_id IS NOT NULL)
                        OR (after_status = 'NONE' AND source_observation_id IS NULL)
                    )
                )
            )
        )
    );
