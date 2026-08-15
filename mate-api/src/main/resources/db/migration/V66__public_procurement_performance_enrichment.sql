-- 공공조달 공사실적 step의 여섯 기간별 호출 결과를 부모 step attempt와 함께 내구 보존한다.
-- scalar cursor 대신 기간별 row를 사용하여 성공 기간을 재호출하지 않고 실패 기간만 다음 attempt에서 재시도한다.
CREATE TABLE company_procurement_performance_period_results (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL,
    step_id UUID NOT NULL,
    period_ordinal SMALLINT NOT NULL,
    basis_year SMALLINT NOT NULL,
    period_type VARCHAR(20) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    status VARCHAR(30) NOT NULL,
    last_attempt_no SMALLINT NOT NULL DEFAULT 0,
    acquisition_mode VARCHAR(30),
    resolved_observation_id UUID,
    failure_category VARCHAR(80),
    resolved_at TIMESTAMPTZ,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_procurement_performance_period_step_ordinal
        UNIQUE (step_id, period_ordinal),
    CONSTRAINT uq_company_procurement_performance_period_step_range
        UNIQUE (step_id, period_start, period_end),
    CONSTRAINT fk_company_procurement_performance_period_step_run
        FOREIGN KEY (step_id, run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_company_procurement_performance_period_ordinal
        CHECK (period_ordinal BETWEEN 0 AND 5),
    CONSTRAINT chk_company_procurement_performance_period_year
        CHECK (basis_year BETWEEN 1900 AND 9999),
    CONSTRAINT chk_company_procurement_performance_period_type
        CHECK (period_type IN ('CURRENT_YTD', 'COMPLETED_YEAR')),
    CONSTRAINT chk_company_procurement_performance_period_range
        CHECK (
            basis_year = EXTRACT(YEAR FROM period_start)
            AND basis_year = EXTRACT(YEAR FROM period_end)
            AND period_start = make_date(basis_year, 1, 1)
            AND period_end = (date_trunc('month', period_end) + INTERVAL '1 month - 1 day')::date
            AND (
                (
                    period_type = 'CURRENT_YTD'
                    AND period_ordinal = 0
                )
                OR
                (
                    period_type = 'COMPLETED_YEAR'
                    AND period_ordinal BETWEEN 1 AND 5
                    AND period_end = make_date(basis_year, 12, 31)
                )
            )
        ),
    CONSTRAINT chk_company_procurement_performance_period_status
        CHECK (
            status IN (
                'PENDING',
                'SUCCESS',
                'NO_DATA',
                'IDENTITY_MISMATCH',
                'TRANSIENT_FAILURE',
                'PERMANENT_FAILURE'
            )
        ),
    CONSTRAINT chk_company_procurement_performance_period_attempt
        CHECK (last_attempt_no BETWEEN 0 AND 4),
    CONSTRAINT chk_company_procurement_performance_period_version
        CHECK (version >= 0),
    CONSTRAINT chk_company_procurement_performance_period_failure
        CHECK (
            failure_category IS NULL
            OR char_length(failure_category) BETWEEN 1 AND 80
        ),
    CONSTRAINT chk_company_procurement_performance_period_result_shape
        CHECK (
            (
                status = 'PENDING'
                AND acquisition_mode IS NULL
                AND resolved_observation_id IS NULL
                AND failure_category IS NULL
                AND resolved_at IS NULL
            )
            OR
            (
                status = 'SUCCESS'
                AND last_attempt_no BETWEEN 1 AND 4
                AND acquisition_mode IN ('FRESH', 'REUSED_COMPLETED_YEAR')
                AND resolved_observation_id IS NOT NULL
                AND failure_category IS NULL
                AND resolved_at IS NOT NULL
                AND (acquisition_mode <> 'REUSED_COMPLETED_YEAR' OR period_type = 'COMPLETED_YEAR')
            )
            OR
            (
                status = 'NO_DATA'
                AND last_attempt_no BETWEEN 1 AND 4
                AND acquisition_mode = 'FRESH'
                AND resolved_observation_id IS NULL
                AND failure_category IS NULL
                AND resolved_at IS NOT NULL
            )
            OR
            (
                status IN ('IDENTITY_MISMATCH', 'TRANSIENT_FAILURE', 'PERMANENT_FAILURE')
                AND last_attempt_no BETWEEN 1 AND 4
                AND acquisition_mode = 'FRESH'
                AND resolved_observation_id IS NULL
                AND failure_category IS NOT NULL
                AND resolved_at IS NOT NULL
            )
        ),
    CONSTRAINT chk_company_procurement_performance_period_lifecycle
        CHECK (
            updated_at >= created_at
            AND (resolved_at IS NULL OR resolved_at <= updated_at)
        )
);

-- 성공 응답만 append-only observation으로 저장한다. company_id는 ADMIN이면 즉시 설정하고
-- SIGNUP이면 NULL로 동결한 뒤 회사 등록 transaction이 한 번만 연결할 수 있다.
CREATE TABLE company_procurement_performance_observations (
    id UUID PRIMARY KEY,
    company_id BIGINT,
    run_id UUID NOT NULL,
    step_id UUID NOT NULL,
    basis_year SMALLINT NOT NULL,
    period_type VARCHAR(20) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    link_system_name VARCHAR(200) NOT NULL,
    construction_contract_count NUMERIC(25, 0) NOT NULL,
    construction_contract_amount NUMERIC(30, 0) NOT NULL,
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_procurement_performance_observation_id_period
        UNIQUE (id, basis_year, period_type, period_start, period_end),
    CONSTRAINT uq_company_procurement_performance_observation_step_range
        UNIQUE (step_id, period_start, period_end),
    CONSTRAINT fk_company_procurement_performance_observation_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_procurement_performance_observation_step_run
        FOREIGN KEY (step_id, run_id)
        REFERENCES company_profile_enrichment_steps(id, run_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_company_procurement_performance_observation_year
        CHECK (basis_year BETWEEN 1900 AND 9999),
    CONSTRAINT chk_company_procurement_performance_observation_type
        CHECK (period_type IN ('CURRENT_YTD', 'COMPLETED_YEAR')),
    CONSTRAINT chk_company_procurement_performance_observation_range
        CHECK (
            basis_year = EXTRACT(YEAR FROM period_start)
            AND basis_year = EXTRACT(YEAR FROM period_end)
            AND period_start = make_date(basis_year, 1, 1)
            AND period_end = (date_trunc('month', period_end) + INTERVAL '1 month - 1 day')::date
            AND (
                period_type = 'CURRENT_YTD'
                OR period_end = make_date(basis_year, 12, 31)
            )
        ),
    CONSTRAINT chk_company_procurement_performance_observation_link_name
        CHECK (
            char_length(link_system_name) BETWEEN 1 AND 200
            AND link_system_name !~ '[[:cntrl:]]'
        ),
    CONSTRAINT chk_company_procurement_performance_observation_values
        CHECK (
            construction_contract_count >= 0
            AND construction_contract_amount >= 0
        ),
    CONSTRAINT chk_company_procurement_performance_observation_lifecycle
        CHECK (created_at >= observed_at)
);

ALTER TABLE company_procurement_performance_period_results
    ADD CONSTRAINT fk_company_procurement_performance_period_observation
        FOREIGN KEY (
            resolved_observation_id,
            basis_year,
            period_type,
            period_start,
            period_end
        )
        REFERENCES company_procurement_performance_observations(
            id,
            basis_year,
            period_type,
            period_start,
            period_end
        )
        ON DELETE RESTRICT;

CREATE INDEX idx_company_procurement_performance_period_resumable
    ON company_procurement_performance_period_results(step_id, status, last_attempt_no, period_ordinal);

CREATE INDEX idx_company_procurement_performance_observation_company_period
    ON company_procurement_performance_observations(
        company_id,
        period_type,
        period_start,
        period_end,
        observed_at DESC,
        id DESC
    )
    WHERE company_id IS NOT NULL;

CREATE INDEX idx_company_procurement_performance_observation_reuse
    ON company_procurement_performance_observations(
        period_type,
        period_start,
        period_end,
        observed_at DESC,
        id DESC
    );

-- observation의 수치·기간·원천은 불변이고 company_id만 NULL에서 한 회사로 한 번 연결할 수 있다.
CREATE FUNCTION enforce_company_procurement_performance_observation_ownership()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF (to_jsonb(NEW) - 'company_id') IS DISTINCT FROM (to_jsonb(OLD) - 'company_id') THEN
        RAISE EXCEPTION 'company procurement performance observation is append-only';
    END IF;
    IF OLD.company_id IS NOT NULL AND NEW.company_id IS DISTINCT FROM OLD.company_id THEN
        RAISE EXCEPTION 'company procurement performance observation ownership is immutable';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_company_procurement_performance_observation_ownership
BEFORE UPDATE ON company_procurement_performance_observations
FOR EACH ROW
EXECUTE FUNCTION enforce_company_procurement_performance_observation_ownership();
