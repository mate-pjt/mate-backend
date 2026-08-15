-- SIGNUP run은 connection 상태와 무관하게 역사 전체에서 정확히 하나만 허용한다.
DO $$
BEGIN
    IF EXISTS (
        SELECT account_business_connection_id
        FROM company_profile_enrichment_runs
        WHERE trigger_type = 'SIGNUP'
        GROUP BY account_business_connection_id
        HAVING count(*) > 1
    ) THEN
        RAISE EXCEPTION 'duplicate historical signup enrichment runs exist';
    END IF;
END;
$$;

DROP INDEX uq_company_profile_enrichment_runs_active_connection;

CREATE UNIQUE INDEX uq_company_profile_enrichment_runs_signup_connection
    ON company_profile_enrichment_runs(account_business_connection_id)
    WHERE trigger_type = 'SIGNUP';

-- 기존 ACTIVE NUMBER_ONLY connection은 legacy 결과를 성공으로 추정하지 않고 세 source를 새로 실행한다.
CREATE TEMPORARY TABLE mat77_v61_signup_run_backfill (
    connection_id UUID PRIMARY KEY,
    account_id BIGINT NOT NULL,
    run_id UUID NOT NULL UNIQUE
) ON COMMIT DROP;

INSERT INTO mat77_v61_signup_run_backfill(connection_id, account_id, run_id)
SELECT connection.id, connection.account_id, gen_random_uuid()
FROM account_business_connections connection
WHERE connection.status = 'ACTIVE'
  AND connection.source = 'NUMBER_ONLY'
  AND NOT EXISTS (
      SELECT 1
      FROM company_profile_enrichment_runs run
      WHERE run.account_business_connection_id = connection.id
        AND run.trigger_type = 'SIGNUP'
  );

INSERT INTO company_profile_enrichment_runs (
    id,
    account_business_connection_id,
    company_id,
    requested_by_account_id,
    trigger_type,
    status,
    total_steps,
    completed_steps,
    started_at,
    completed_at,
    created_at,
    updated_at
)
SELECT
    backfill.run_id,
    backfill.connection_id,
    NULL,
    backfill.account_id,
    'SIGNUP',
    'PENDING',
    3,
    0,
    NULL,
    NULL,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
FROM mat77_v61_signup_run_backfill backfill;

INSERT INTO company_profile_enrichment_steps (
    id,
    run_id,
    step_type,
    status,
    attempt_count,
    next_attempt_at,
    lease_owner,
    lease_until,
    last_attempt_started_at,
    last_failure_category,
    completed_at,
    created_at,
    updated_at,
    report_snapshot_id
)
SELECT
    gen_random_uuid(),
    backfill.run_id,
    step_type.value,
    'PENDING',
    0,
    CURRENT_TIMESTAMP,
    NULL,
    NULL,
    NULL,
    NULL,
    NULL,
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    NULL
FROM mat77_v61_signup_run_backfill backfill
CROSS JOIN (
    VALUES
        ('NARA_REGISTERED_INDUSTRIES'),
        ('G2B_CAPABILITY_REPORT'),
        ('PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE')
) AS step_type(value);

-- 신규 run이 legacy NARA worker와 경쟁하지 않도록 non-terminal legacy job만 종료한다.
UPDATE account_business_connection_enrichment_jobs legacy_job
SET status = 'CANCELLED',
    next_attempt_at = NULL,
    lease_owner = NULL,
    lease_until = NULL,
    last_failure_category = NULL,
    completed_at = CURRENT_TIMESTAMP,
    updated_at = CURRENT_TIMESTAMP
WHERE legacy_job.status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT')
  AND EXISTS (
      SELECT 1
      FROM company_profile_enrichment_runs run
      WHERE run.account_business_connection_id = legacy_job.connection_id
        AND run.trigger_type = 'SIGNUP'
  );

DO $$
BEGIN
    IF EXISTS (
        SELECT connection.id
        FROM account_business_connections connection
        LEFT JOIN company_profile_enrichment_runs run
          ON run.account_business_connection_id = connection.id
         AND run.trigger_type = 'SIGNUP'
        WHERE connection.status = 'ACTIVE'
          AND connection.source = 'NUMBER_ONLY'
        GROUP BY connection.id
        HAVING count(run.id) <> 1
    ) THEN
        RAISE EXCEPTION 'active number-only connection must have exactly one signup enrichment run';
    END IF;

    IF EXISTS (
        SELECT connection.id
        FROM account_business_connections connection
        JOIN company_profile_enrichment_runs run
          ON run.account_business_connection_id = connection.id
         AND run.trigger_type = 'SIGNUP'
        WHERE connection.status = 'ACTIVE'
          AND connection.source = 'NUMBER_ONLY'
          AND run.status = 'CANCELLED'
    ) THEN
        RAISE EXCEPTION 'active number-only connection cannot reuse a cancelled signup enrichment run';
    END IF;

    IF EXISTS (
        SELECT run.id
        FROM company_profile_enrichment_runs run
        JOIN account_business_connections connection
          ON connection.id = run.account_business_connection_id
        LEFT JOIN company_profile_enrichment_steps step ON step.run_id = run.id
        WHERE run.trigger_type = 'SIGNUP'
          AND connection.status = 'ACTIVE'
          AND connection.source = 'NUMBER_ONLY'
        GROUP BY run.id
        HAVING count(step.id) <> 3
           OR count(DISTINCT step.step_type) <> 3
           OR count(*) FILTER (
               WHERE step.step_type IN (
                   'NARA_REGISTERED_INDUSTRIES',
                   'G2B_CAPABILITY_REPORT',
                   'PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE'
               )
           ) <> 3
    ) THEN
        RAISE EXCEPTION 'active signup enrichment run must have the exact three steps';
    END IF;
END;
$$;
