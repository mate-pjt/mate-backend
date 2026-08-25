ALTER TABLE company_industry_representative_history
    DROP CONSTRAINT chk_company_industry_representative_history_action,
    ADD CONSTRAINT chk_company_industry_representative_history_action
        CHECK (action IN ('LEGACY_BASELINE', 'INITIAL', 'UPDATE'));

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
            action = 'INITIAL'
            AND before_status IS NULL
            AND before_selected_company_industry_id IS NULL
            AND value_source = 'AUTO_INITIAL'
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
