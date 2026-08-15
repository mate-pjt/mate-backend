-- 회원가입 connection 또는 기존 company 하나를 대상으로 세 source 보강 step의 집계 진행률을 보존한다.
-- step 완료 수는 application/domain 정책이 갱신하며 cross-table count trigger는 사용하지 않는다.
CREATE TABLE company_profile_enrichment_runs (
    id UUID PRIMARY KEY,
    account_business_connection_id UUID,
    company_id BIGINT,
    requested_by_account_id BIGINT NOT NULL,
    trigger_type VARCHAR(30) NOT NULL,
    status VARCHAR(20) NOT NULL,
    total_steps INTEGER NOT NULL,
    completed_steps INTEGER NOT NULL,
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_profile_enrichment_runs_connection
        FOREIGN KEY (account_business_connection_id)
        REFERENCES account_business_connections(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_profile_enrichment_runs_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_profile_enrichment_runs_requester
        FOREIGN KEY (requested_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_profile_enrichment_runs_trigger
        CHECK (trigger_type IN ('SIGNUP', 'ADMIN_REFRESH')),
    CONSTRAINT chk_company_profile_enrichment_runs_status
        CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT chk_company_profile_enrichment_runs_target
        CHECK (
            (
                trigger_type = 'SIGNUP'
                AND account_business_connection_id IS NOT NULL
                AND company_id IS NULL
            )
            OR
            (
                trigger_type = 'ADMIN_REFRESH'
                AND account_business_connection_id IS NULL
                AND company_id IS NOT NULL
            )
        ),
    CONSTRAINT chk_company_profile_enrichment_runs_progress
        CHECK (total_steps = 3 AND completed_steps BETWEEN 0 AND total_steps),
    CONSTRAINT chk_company_profile_enrichment_runs_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'PENDING'
                    AND completed_steps = 0
                    AND started_at IS NULL
                    AND completed_at IS NULL
                    AND updated_at = created_at
                )
                OR
                (
                    status = 'RUNNING'
                    AND completed_steps BETWEEN 0 AND 2
                    AND started_at IS NOT NULL
                    AND started_at >= created_at
                    AND started_at <= updated_at
                    AND completed_at IS NULL
                )
                OR
                (
                    status = 'COMPLETED'
                    AND completed_steps = total_steps
                    AND started_at IS NOT NULL
                    AND started_at >= created_at
                    AND completed_at IS NOT NULL
                    AND completed_at >= started_at
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'CANCELLED'
                    AND completed_steps = total_steps
                    AND (started_at IS NULL OR started_at >= created_at)
                    AND completed_at IS NOT NULL
                    AND completed_at >= COALESCE(started_at, created_at)
                    AND completed_at = updated_at
                )
            )
        )
);

-- 같은 connection이나 company에는 동시에 하나의 진행 중 run만 존재할 수 있다.
CREATE UNIQUE INDEX uq_company_profile_enrichment_runs_active_connection
    ON company_profile_enrichment_runs(account_business_connection_id)
    WHERE account_business_connection_id IS NOT NULL AND status IN ('PENDING', 'RUNNING');

CREATE UNIQUE INDEX uq_company_profile_enrichment_runs_active_company
    ON company_profile_enrichment_runs(company_id)
    WHERE company_id IS NOT NULL AND status IN ('PENDING', 'RUNNING');

-- source별 실행 상태와 lease fence를 run 아래 한 행으로 보존한다.
CREATE TABLE company_profile_enrichment_steps (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL,
    step_type VARCHAR(60) NOT NULL,
    status VARCHAR(30) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_attempt_started_at TIMESTAMPTZ,
    last_failure_category VARCHAR(80),
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_profile_enrichment_steps_run_type UNIQUE (run_id, step_type),
    CONSTRAINT fk_company_profile_enrichment_steps_run
        FOREIGN KEY (run_id) REFERENCES company_profile_enrichment_runs(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_profile_enrichment_steps_type
        CHECK (
            step_type IN (
                'NARA_REGISTERED_INDUSTRIES',
                'G2B_CAPABILITY_REPORT',
                'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE'
            )
        ),
    CONSTRAINT chk_company_profile_enrichment_steps_status
        CHECK (
            status IN (
                'PENDING',
                'PROCESSING',
                'TRANSIENT_FAILURE',
                'SUCCESS',
                'NO_DATA',
                'IDENTITY_MISMATCH',
                'PERMANENT_FAILURE',
                'CANCELLED'
            )
        ),
    CONSTRAINT chk_company_profile_enrichment_steps_attempt
        CHECK (attempt_count BETWEEN 0 AND 4),
    CONSTRAINT chk_company_profile_enrichment_steps_lease_pair
        CHECK ((lease_owner IS NULL) = (lease_until IS NULL)),
    CONSTRAINT chk_company_profile_enrichment_steps_failure
        CHECK (last_failure_category IS NULL OR btrim(last_failure_category) <> ''),
    CONSTRAINT chk_company_profile_enrichment_steps_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'PENDING'
                    AND attempt_count = 0
                    AND next_attempt_at IS NOT NULL
                    AND next_attempt_at = created_at
                    AND lease_owner IS NULL
                    AND last_attempt_started_at IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at IS NULL
                    AND updated_at = created_at
                )
                OR
                (
                    status = 'PROCESSING'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NOT NULL
                    AND lease_until IS NOT NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_attempt_started_at >= created_at
                    AND lease_until > last_attempt_started_at
                    AND last_failure_category IS NULL
                    AND completed_at IS NULL
                    AND updated_at = last_attempt_started_at
                )
                OR
                (
                    status = 'TRANSIENT_FAILURE'
                    AND attempt_count BETWEEN 1 AND 3
                    AND next_attempt_at IS NOT NULL
                    AND next_attempt_at = updated_at + CASE attempt_count
                        WHEN 1 THEN INTERVAL '5 seconds'
                        WHEN 2 THEN INTERVAL '10 seconds'
                        WHEN 3 THEN INTERVAL '15 seconds'
                    END
                    AND lease_owner IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_attempt_started_at >= created_at
                    AND last_attempt_started_at <= updated_at
                    AND last_failure_category IS NOT NULL
                    AND completed_at IS NULL
                )
                OR
                (
                    status IN ('SUCCESS', 'NO_DATA')
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_attempt_started_at >= created_at
                    AND last_attempt_started_at <= updated_at
                    AND last_failure_category IS NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status IN ('IDENTITY_MISMATCH', 'PERMANENT_FAILURE')
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_attempt_started_at >= created_at
                    AND last_attempt_started_at <= updated_at
                    AND last_failure_category IS NOT NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'CANCELLED'
                    AND attempt_count BETWEEN 0 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                    AND (
                        (attempt_count = 0 AND last_attempt_started_at IS NULL)
                        OR
                        (
                            attempt_count BETWEEN 1 AND 4
                            AND last_attempt_started_at IS NOT NULL
                            AND last_attempt_started_at >= created_at
                            AND last_attempt_started_at <= updated_at
                        )
                    )
                )
            )
        )
);

CREATE INDEX idx_company_profile_enrichment_steps_due
    ON company_profile_enrichment_steps(next_attempt_at, id)
    WHERE status IN ('PENDING', 'TRANSIENT_FAILURE');

CREATE INDEX idx_company_profile_enrichment_steps_stale_lease
    ON company_profile_enrichment_steps(lease_until, id)
    WHERE status = 'PROCESSING';
