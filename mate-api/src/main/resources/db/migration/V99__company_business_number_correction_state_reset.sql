-- 기존 번호에서 자동 반영된 값은 원본 근거를 남긴 채 현재 회사에서만 해제한다.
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
                    AND action IN ('ADD', 'REMOVE')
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

-- 기존 번호에서 자동으로 정한 대표 업종은 원래 공개자료 근거를 남기고 현재 선택만 해제한다.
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
                OR (representative_status = 'UNDETERMINED' AND selected_company_industry_id IS NULL)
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
                        OR (
                            before_status IN ('SELECTED', 'NONE')
                            AND after_status = 'UNDETERMINED'
                            AND after_selected_company_industry_id IS NULL
                        )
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

ALTER TABLE company_construction_capability_entries
    DROP CONSTRAINT chk_capability_entry_source_shape,
    ADD CONSTRAINT chk_capability_entry_source_shape CHECK (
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
            AND action IN ('ADD', 'UPDATE', 'REMOVE')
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
            AND action IN ('ADD', 'UPDATE', 'REMOVE')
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

-- 과거 공사실적은 수집 당시 회사에 남기고 현재 화면에서 제외된 시각만 한 번 기록한다.
ALTER TABLE company_procurement_performance_observations
    ADD COLUMN detached_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_company_procurement_performance_observation_detachment CHECK (
        detached_at IS NULL
        OR (company_id IS NOT NULL AND detached_at >= created_at)
    );

CREATE OR REPLACE FUNCTION enforce_company_procurement_performance_observation_ownership()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF (to_jsonb(NEW) - 'company_id' - 'detached_at')
        IS DISTINCT FROM (to_jsonb(OLD) - 'company_id' - 'detached_at') THEN
        RAISE EXCEPTION 'company procurement performance observation is append-only';
    END IF;
    IF OLD.company_id IS NOT NULL AND NEW.company_id IS DISTINCT FROM OLD.company_id THEN
        RAISE EXCEPTION 'company procurement performance observation ownership is immutable';
    END IF;
    IF OLD.detached_at IS NOT NULL AND NEW.detached_at IS DISTINCT FROM OLD.detached_at THEN
        RAISE EXCEPTION 'company procurement performance observation detachment is immutable';
    END IF;
    IF OLD.company_id IS NULL AND NEW.detached_at IS NOT NULL THEN
        RAISE EXCEPTION 'unowned company procurement performance observation cannot be detached';
    END IF;
    RETURN NEW;
END;
$$;

DROP INDEX idx_company_procurement_performance_observation_company_period;
CREATE INDEX idx_company_procurement_performance_observation_company_period
    ON company_procurement_performance_observations(
        company_id,
        period_type,
        period_start,
        period_end,
        observed_at DESC,
        id DESC
    )
    WHERE company_id IS NOT NULL AND detached_at IS NULL;

-- 공개정보 조회를 시작할 때 사용한 사업자번호를 이후 회사 번호와 무관한 이력으로 보존한다.
ALTER TABLE company_profile_enrichment_runs
    ADD COLUMN business_number CHAR(10);

UPDATE company_profile_enrichment_runs enrichment_run
SET business_number = connection.business_number
FROM account_business_connections connection
WHERE enrichment_run.trigger_type = 'SIGNUP'
  AND connection.id = enrichment_run.account_business_connection_id;

UPDATE company_profile_enrichment_runs enrichment_run
SET business_number = company.business_number
FROM companies company
WHERE enrichment_run.trigger_type = 'ADMIN_REFRESH'
  AND company.id = enrichment_run.company_id;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM company_profile_enrichment_runs WHERE business_number IS NULL) THEN
        RAISE EXCEPTION 'company profile enrichment run business number backfill failed';
    END IF;
END;
$$;

CREATE FUNCTION fill_company_profile_enrichment_run_business_number()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    target_business_number CHAR(10);
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.business_number IS DISTINCT FROM OLD.business_number THEN
            RAISE EXCEPTION 'company profile enrichment run business number is immutable';
        END IF;
        RETURN NEW;
    END IF;

    IF NEW.trigger_type = 'SIGNUP' THEN
        SELECT business_number
        INTO target_business_number
        FROM account_business_connections
        WHERE id = NEW.account_business_connection_id;
    ELSIF NEW.trigger_type = 'ADMIN_REFRESH' THEN
        SELECT business_number
        INTO target_business_number
        FROM companies
        WHERE id = NEW.company_id;
    END IF;

    IF target_business_number IS NULL THEN
        RAISE EXCEPTION 'company profile enrichment run target business number is missing';
    END IF;
    IF NEW.business_number IS NULL THEN
        NEW.business_number := target_business_number;
    ELSIF NEW.business_number IS DISTINCT FROM target_business_number THEN
        RAISE EXCEPTION 'company profile enrichment run business number does not match target';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_company_profile_enrichment_run_business_number
BEFORE INSERT OR UPDATE OF business_number
ON company_profile_enrichment_runs
FOR EACH ROW
EXECUTE FUNCTION fill_company_profile_enrichment_run_business_number();

ALTER TABLE company_profile_enrichment_runs
    ALTER COLUMN business_number SET NOT NULL,
    ADD CONSTRAINT fk_company_profile_enrichment_runs_business_identity
        FOREIGN KEY (business_number) REFERENCES business_identities(business_number) ON DELETE RESTRICT;

-- 새 공개자료가 없는 번호 정정은 기존 제안을 대체 처리하지 않고 적용 불가 사유로 끝낸다.
ALTER TABLE company_profile_change_proposal_items
    ADD COLUMN invalidation_reason VARCHAR(50),
    ADD COLUMN invalidated_at TIMESTAMPTZ,
    DROP CONSTRAINT chk_profile_item_status,
    DROP CONSTRAINT chk_profile_item_lifecycle,
    ADD CONSTRAINT chk_profile_item_status
        CHECK (status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'SUPERSEDED', 'INVALIDATED')),
    ADD CONSTRAINT chk_profile_item_invalidation_reason
        CHECK (invalidation_reason IS NULL OR invalidation_reason = 'BUSINESS_NUMBER_CORRECTED'),
    ADD CONSTRAINT chk_profile_item_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                status = 'PENDING'
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND invalidation_reason IS NULL
                AND invalidated_at IS NULL
            )
            OR
            (
                status IN ('ACCEPTED', 'REJECTED')
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND decided_by_account_id IS NOT NULL
                AND decided_at IS NOT NULL
                AND invalidation_reason IS NULL
                AND invalidated_at IS NULL
            )
            OR
            (
                status = 'SUPERSEDED'
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND invalidation_reason IS NULL
                AND invalidated_at IS NULL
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
            OR
            (
                status = 'INVALIDATED'
                AND superseded_by_snapshot_id IS NULL
                AND superseded_by_run_id IS NULL
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND invalidation_reason = 'BUSINESS_NUMBER_CORRECTED'
                AND invalidated_at IS NOT NULL
                AND invalidated_at >= created_at
                AND invalidated_at <= updated_at
            )
        )
    );

ALTER TABLE company_profile_change_proposals
    DROP CONSTRAINT chk_profile_proposal_status,
    ADD CONSTRAINT chk_profile_proposal_status
        CHECK (status IN ('PENDING', 'PARTIALLY_DECIDED', 'DECIDED', 'SUPERSEDED', 'INVALIDATED'));
