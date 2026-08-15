-- ADMIN refresh 요청 key는 요청자 계정 범위에서 감사하고, 회사의 단일 active run을 여러 ADMIN이 공유한다.
ALTER TABLE company_profile_enrichment_runs
    ADD CONSTRAINT uq_company_profile_enrichment_runs_id_company UNIQUE (id, company_id);

CREATE TABLE company_profile_enrichment_run_requests (
    requested_by_account_id BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    company_id BIGINT NOT NULL,
    run_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (requested_by_account_id, idempotency_key),
    CONSTRAINT fk_company_profile_enrichment_run_requests_account
        FOREIGN KEY (requested_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_profile_enrichment_run_requests_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_profile_enrichment_run_requests_run_company
        FOREIGN KEY (run_id, company_id)
        REFERENCES company_profile_enrichment_runs(id, company_id)
        ON DELETE RESTRICT
);

CREATE INDEX idx_company_profile_enrichment_run_requests_run
    ON company_profile_enrichment_run_requests(run_id);

-- G2B step 성공에 사용한 authoritative snapshot을 후속 signup promotion이 재사용할 수 있게 보존한다.
ALTER TABLE company_profile_enrichment_steps
    ADD COLUMN report_snapshot_id UUID,
    ADD CONSTRAINT fk_company_profile_enrichment_steps_report_snapshot
        FOREIGN KEY (report_snapshot_id)
        REFERENCES procurement_company_report_snapshots(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_profile_enrichment_steps_report_snapshot
        CHECK (
            (
                step_type = 'G2B_CAPABILITY_REPORT'
                AND status = 'SUCCESS'
                AND report_snapshot_id IS NOT NULL
            )
            OR
            (
                NOT (step_type = 'G2B_CAPABILITY_REPORT' AND status = 'SUCCESS')
                AND report_snapshot_id IS NULL
            )
        );

DROP INDEX idx_company_profile_enrichment_steps_stale_lease;
CREATE INDEX idx_company_profile_enrichment_steps_stale_lease
    ON company_profile_enrichment_steps(lease_until, attempt_count, id)
    INCLUDE (run_id)
    WHERE status = 'PROCESSING';

-- authoritative full snapshot을 활성 등록 회사 전체에 bounded keyset fan-out하는 durable job이다.
CREATE TABLE company_profile_report_projection_jobs (
    id UUID PRIMARY KEY,
    snapshot_id UUID NOT NULL UNIQUE,
    status VARCHAR(30) NOT NULL,
    target_company_id_upper_bound BIGINT NOT NULL,
    cursor_company_id BIGINT NOT NULL DEFAULT 0,
    page_attempt_count INTEGER NOT NULL DEFAULT 0,
    lease_version BIGINT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_attempt_started_at TIMESTAMPTZ,
    processed_company_count INTEGER NOT NULL DEFAULT 0,
    failed_company_count INTEGER NOT NULL DEFAULT 0,
    last_failure_category VARCHAR(80),
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_profile_report_projection_jobs_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_profile_report_projection_jobs_status
        CHECK (
            status IN (
                'PENDING',
                'PROCESSING',
                'TRANSIENT_FAILURE',
                'COMPLETED',
                'PARTIALLY_COMPLETED',
                'PERMANENT_FAILURE'
            )
        ),
    CONSTRAINT chk_company_profile_report_projection_jobs_bounds
        CHECK (
            target_company_id_upper_bound >= 0
            AND cursor_company_id BETWEEN 0 AND target_company_id_upper_bound
            AND page_attempt_count BETWEEN 0 AND 4
            AND lease_version >= 0
            AND processed_company_count >= 0
            AND failed_company_count >= 0
        ),
    CONSTRAINT chk_company_profile_report_projection_jobs_lease_pair
        CHECK ((lease_owner IS NULL) = (lease_until IS NULL)),
    CONSTRAINT chk_company_profile_report_projection_jobs_failure
        CHECK (
            last_failure_category IS NULL
            OR char_length(last_failure_category) BETWEEN 1 AND 80
        ),
    CONSTRAINT chk_company_profile_report_projection_jobs_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'PENDING'
                    AND page_attempt_count = 0
                    AND next_attempt_at IS NOT NULL
                    AND lease_owner IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at IS NULL
                )
                OR
                (
                    status = 'PROCESSING'
                    AND page_attempt_count BETWEEN 1 AND 4
                    AND lease_version > 0
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NOT NULL
                    AND lease_until > last_attempt_started_at
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NULL
                    AND completed_at IS NULL
                    AND updated_at = last_attempt_started_at
                )
                OR
                (
                    status = 'TRANSIENT_FAILURE'
                    AND page_attempt_count BETWEEN 1 AND 3
                    AND next_attempt_at = updated_at + CASE page_attempt_count
                        WHEN 1 THEN INTERVAL '5 seconds'
                        WHEN 2 THEN INTERVAL '10 seconds'
                        WHEN 3 THEN INTERVAL '15 seconds'
                    END
                    AND lease_owner IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NOT NULL
                    AND completed_at IS NULL
                )
                OR
                (
                    status = 'COMPLETED'
                    AND cursor_company_id = target_company_id_upper_bound
                    AND failed_company_count = 0
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'PARTIALLY_COMPLETED'
                    AND cursor_company_id = target_company_id_upper_bound
                    AND failed_company_count > 0
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'PERMANENT_FAILURE'
                    AND page_attempt_count = 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND last_failure_category IS NOT NULL
                    AND completed_at = updated_at
                )
            )
        )
);

CREATE INDEX idx_company_profile_report_projection_jobs_due
    ON company_profile_report_projection_jobs(next_attempt_at, id)
    WHERE status IN ('PENDING', 'TRANSIENT_FAILURE');

CREATE INDEX idx_company_profile_report_projection_jobs_stale_lease
    ON company_profile_report_projection_jobs(lease_until, page_attempt_count, id)
    WHERE status = 'PROCESSING';

-- 회사별 deterministic source anomaly만 안전한 code로 남기며 원문 값은 보존하지 않는다.
CREATE TABLE company_profile_report_projection_job_failures (
    id BIGSERIAL PRIMARY KEY,
    job_id UUID NOT NULL,
    company_id BIGINT NOT NULL,
    failure_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_profile_report_projection_job_failures_job
        FOREIGN KEY (job_id) REFERENCES company_profile_report_projection_jobs(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_profile_report_projection_job_failures_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_profile_report_projection_job_failure_company
        UNIQUE (job_id, company_id),
    CONSTRAINT chk_company_profile_report_projection_job_failures_code
        CHECK (char_length(failure_code) BETWEEN 1 AND 80)
);

-- 배포 전 이미 존재한 historical snapshot 전체가 아니라 최신 authoritative snapshot 한 건만 backfill한다.
-- active registered company가 없으면 upper bound 0인 job을 만들고 worker 첫 tick이 빈 완료로 닫는다.
WITH latest_authoritative_snapshot AS (
    SELECT id, processed_at
    FROM procurement_company_report_snapshots
    WHERE source = 'G2B_REPORT' AND status = 'PROCESSED'
    ORDER BY snapshot_date DESC, processed_at DESC, id DESC
    LIMIT 1
), active_registered_upper_bound AS (
    SELECT COALESCE(MAX(company.id), 0) AS company_id
    FROM companies company
    WHERE company.deleted_at IS NULL
      AND EXISTS (
          SELECT 1
          FROM company_memberships membership
          WHERE membership.company_id = company.id
            AND membership.status = 'ACTIVE'
      )
)
INSERT INTO company_profile_report_projection_jobs (
    id,
    snapshot_id,
    status,
    target_company_id_upper_bound,
    cursor_company_id,
    page_attempt_count,
    lease_version,
    next_attempt_at,
    processed_company_count,
    failed_company_count,
    created_at,
    updated_at
)
SELECT
    snapshot.id,
    snapshot.id,
    'PENDING',
    target.company_id,
    0,
    0,
    0,
    snapshot.processed_at,
    0,
    0,
    snapshot.processed_at,
    snapshot.processed_at
FROM latest_authoritative_snapshot snapshot
CROSS JOIN active_registered_upper_bound target
ON CONFLICT (snapshot_id) DO NOTHING;
