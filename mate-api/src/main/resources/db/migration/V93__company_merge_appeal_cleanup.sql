-- 거절된 회사의 이의제기와 만료 후 정리 상태를 기존 case에 이어서 기록한다.
ALTER TABLE company_merge_cases
    DROP CONSTRAINT chk_company_merge_cases_status,
    DROP CONSTRAINT chk_company_merge_cases_terminal_shape,
    ADD COLUMN appeal_submitted_by_account_id BIGINT,
    ADD COLUMN appeal_submitted_at TIMESTAMPTZ,
    ADD COLUMN cleanup_started_at TIMESTAMPTZ,
    ADD COLUMN cleanup_completed_at TIMESTAMPTZ,
    ADD CONSTRAINT fk_company_merge_cases_appeal_submitter
        FOREIGN KEY (appeal_submitted_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_merge_cases_status
        CHECK (status IN (
            'REVIEW_PENDING',
            'REJECTED',
            'APPEAL_SUBMITTED',
            'FINALIZED',
            'CLEANUP_PENDING',
            'CLEANUP_COMPLETED'
        )),
    ADD CONSTRAINT chk_company_merge_cases_terminal_shape CHECK (
        (
            status = 'REVIEW_PENDING'
            AND rejected_by_account_id IS NULL
            AND rejection_reason IS NULL
            AND rejected_at IS NULL
            AND appeal_due_at IS NULL
            AND appeal_submitted_by_account_id IS NULL
            AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
            AND cleanup_started_at IS NULL
            AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'REJECTED'
            AND rejected_by_account_id IS NOT NULL
            AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL
            AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL
            AND appeal_due_at > rejected_at
            AND appeal_submitted_by_account_id IS NULL
            AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
            AND cleanup_started_at IS NULL
            AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'APPEAL_SUBMITTED'
            AND rejected_by_account_id IS NOT NULL
            AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL
            AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL
            AND appeal_due_at > rejected_at
            AND appeal_submitted_by_account_id IS NOT NULL
            AND appeal_submitted_at IS NOT NULL
            AND appeal_submitted_at >= rejected_at
            AND appeal_submitted_at < appeal_due_at
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
            AND cleanup_started_at IS NULL
            AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'FINALIZED'
            AND rejected_by_account_id IS NULL
            AND rejection_reason IS NULL
            AND rejected_at IS NULL
            AND appeal_due_at IS NULL
            AND appeal_submitted_by_account_id IS NULL
            AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NOT NULL
            AND finalized_member_count IS NOT NULL
            AND finalized_member_count >= 0
            AND finalized_at IS NOT NULL
            AND finalized_at >= created_at
            AND cleanup_started_at IS NULL
            AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'CLEANUP_PENDING'
            AND appeal_submitted_by_account_id IS NULL
            AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
            AND cleanup_started_at IS NOT NULL
            AND cleanup_started_at >= created_at
            AND cleanup_completed_at IS NULL
            AND (
                (
                    rejected_by_account_id IS NULL
                    AND rejection_reason IS NULL
                    AND rejected_at IS NULL
                    AND appeal_due_at IS NULL
                )
                OR (
                    rejected_by_account_id IS NOT NULL
                    AND rejection_reason IS NOT NULL
                    AND rejected_at IS NOT NULL
                    AND appeal_due_at IS NOT NULL
                    AND cleanup_started_at >= appeal_due_at
                )
            )
        )
        OR (
            status = 'CLEANUP_COMPLETED'
            AND appeal_submitted_by_account_id IS NULL
            AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
            AND cleanup_started_at IS NOT NULL
            AND cleanup_started_at >= created_at
            AND cleanup_completed_at IS NOT NULL
            AND cleanup_completed_at >= cleanup_started_at
            AND (
                (
                    rejected_by_account_id IS NULL
                    AND rejection_reason IS NULL
                    AND rejected_at IS NULL
                    AND appeal_due_at IS NULL
                )
                OR (
                    rejected_by_account_id IS NOT NULL
                    AND rejection_reason IS NOT NULL
                    AND rejected_at IS NOT NULL
                    AND appeal_due_at IS NOT NULL
                    AND cleanup_started_at >= appeal_due_at
                )
            )
        )
    );

DROP INDEX uq_company_merge_cases_active_business_number;
CREATE UNIQUE INDEX uq_company_merge_cases_active_business_number
    ON company_merge_cases(business_number)
    WHERE status IN ('REVIEW_PENDING', 'REJECTED', 'APPEAL_SUBMITTED');

DROP INDEX uq_company_merge_cases_active_source_company;
CREATE UNIQUE INDEX uq_company_merge_cases_active_source_company
    ON company_merge_cases(source_company_id)
    WHERE status IN ('REVIEW_PENDING', 'REJECTED', 'APPEAL_SUBMITTED');

CREATE UNIQUE INDEX uq_company_merge_cases_active_verified_company
    ON company_merge_cases(verified_company_id)
    WHERE status IN ('REVIEW_PENDING', 'REJECTED', 'APPEAL_SUBMITTED');

-- 문의와 이의제기 원문은 case 안에 섞지 않고 요청 재전송을 구분할 최소 정보만 둔다.
CREATE TABLE company_merge_contacts (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL,
    source_company_id BIGINT NOT NULL,
    actor_account_id BIGINT NOT NULL,
    actor_membership_id BIGINT NOT NULL,
    type VARCHAR(20) NOT NULL,
    idempotency_key UUID NOT NULL,
    request_hash CHAR(64) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_merge_contacts_case
        FOREIGN KEY (case_id) REFERENCES company_merge_cases(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_contacts_actor_membership
        FOREIGN KEY (actor_membership_id, actor_account_id, source_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_merge_contacts_actor_request
        UNIQUE (actor_account_id, idempotency_key),
    CONSTRAINT chk_company_merge_contacts_type CHECK (type IN ('APPEAL', 'INQUIRY')),
    CONSTRAINT chk_company_merge_contacts_hash CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_merge_contacts_message CHECK (
        message = btrim(message)
        AND message <> ''
        AND char_length(message) <= 1000
        AND message !~ '[[:cntrl:]]'
    )
);

CREATE UNIQUE INDEX uq_company_merge_contacts_case_appeal
    ON company_merge_contacts(case_id)
    WHERE type = 'APPEAL';

CREATE INDEX idx_company_merge_contacts_case_created
    ON company_merge_contacts(case_id, created_at DESC, id DESC);

-- 회사 사용 중지와 실제 데이터 정리를 분리하고 재시작 후에도 이어갈 수 있게 한다.
CREATE TABLE company_merge_cleanup_jobs (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL UNIQUE,
    source_company_id BIGINT NOT NULL UNIQUE,
    state VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_merge_cleanup_jobs_case
        FOREIGN KEY (case_id) REFERENCES company_merge_cases(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_cleanup_jobs_company
        FOREIGN KEY (source_company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_merge_cleanup_jobs_state
        CHECK (state IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'COMPLETED')),
    CONSTRAINT chk_company_merge_cleanup_jobs_attempt CHECK (attempt_count >= 0),
    CONSTRAINT chk_company_merge_cleanup_jobs_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                state = 'PENDING'
                AND attempt_count = 0
                AND next_attempt_at = created_at
                AND lease_owner IS NULL
                AND lease_until IS NULL
                AND last_started_at IS NULL
                AND completed_at IS NULL
            )
            OR (
                state = 'PROCESSING'
                AND attempt_count >= 1
                AND next_attempt_at IS NULL
                AND lease_owner IS NOT NULL
                AND lease_until IS NOT NULL
                AND last_started_at IS NOT NULL
                AND lease_until > last_started_at
                AND updated_at = last_started_at
                AND completed_at IS NULL
            )
            OR (
                state = 'RETRY_WAIT'
                AND attempt_count >= 1
                AND next_attempt_at IS NOT NULL
                AND next_attempt_at > updated_at
                AND lease_owner IS NULL
                AND lease_until IS NULL
                AND last_started_at IS NOT NULL
                AND completed_at IS NULL
            )
            OR (
                state = 'COMPLETED'
                AND attempt_count >= 1
                AND next_attempt_at IS NULL
                AND lease_owner IS NULL
                AND lease_until IS NULL
                AND last_started_at IS NOT NULL
                AND completed_at IS NOT NULL
                AND completed_at >= last_started_at
                AND updated_at = completed_at
            )
        )
    )
);

CREATE INDEX idx_company_merge_cleanup_jobs_due
    ON company_merge_cleanup_jobs(next_attempt_at, id)
    WHERE state IN ('PENDING', 'RETRY_WAIT');

CREATE INDEX idx_company_merge_cleanup_jobs_stale_lease
    ON company_merge_cleanup_jobs(lease_until, id)
    WHERE state = 'PROCESSING';

-- 회사 정리는 기존 문서 purge worker가 바로 처리할 수 있도록 별도 보존 기간을 구분한다.
ALTER TABLE company_documents
    ADD COLUMN company_merge_cleanup_case_id BIGINT,
    ADD CONSTRAINT fk_company_documents_merge_cleanup_case
        FOREIGN KEY (company_merge_cleanup_case_id) REFERENCES company_merge_cases(id) ON DELETE RESTRICT;

ALTER TABLE company_documents
    DROP CONSTRAINT chk_company_documents_lifecycle,
    ADD CONSTRAINT chk_company_documents_lifecycle
        CHECK (
            (
                status = 'ACTIVE'
                AND company_merge_cleanup_case_id IS NULL
                AND current_version_id IS NOT NULL
                AND deleted_at IS NULL
                AND purge_after IS NULL
                AND purged_at IS NULL
                AND purge_state IS NULL
                AND purge_attempt_count IS NULL
                AND purge_next_attempt_at IS NULL
                AND purge_lease_owner IS NULL
                AND purge_lease_until IS NULL
                AND purge_last_started_at IS NULL
                AND purge_last_failed_at IS NULL
                AND purge_last_failure_code IS NULL
                AND updated_at >= created_at
            )
            OR (
                status = 'DELETED'
                AND deleted_at IS NOT NULL
                AND purge_after IS NOT NULL
                AND purged_at IS NULL
                AND (
                    current_version_id IS NOT NULL
                    OR (
                        purge_state = 'PROCESSING'
                        AND current_version_id IS NULL
                        AND replacement_candidate_version_id IS NULL
                    )
                )
                AND deleted_at >= created_at
                AND (
                    (
                        company_merge_cleanup_case_id IS NULL
                        AND purge_after = deleted_at + INTERVAL '30 days'
                    )
                    OR (
                        company_merge_cleanup_case_id IS NOT NULL
                        AND purge_after = deleted_at
                    )
                )
                AND purge_after >= created_at
                AND purge_attempt_count IS NOT NULL
                AND purge_attempt_count >= 0
                AND updated_at >= deleted_at
                AND (
                    (
                        purge_state = 'PENDING'
                        AND purge_attempt_count = 0
                        AND purge_next_attempt_at = purge_after
                        AND purge_lease_owner IS NULL
                        AND purge_lease_until IS NULL
                        AND purge_last_started_at IS NULL
                        AND purge_last_failed_at IS NULL
                        AND purge_last_failure_code IS NULL
                        AND updated_at = deleted_at
                    )
                    OR (
                        purge_state = 'PROCESSING'
                        AND purge_attempt_count >= 1
                        AND purge_next_attempt_at IS NULL
                        AND purge_lease_owner IS NOT NULL
                        AND purge_lease_until IS NOT NULL
                        AND purge_last_started_at IS NOT NULL
                        AND purge_lease_until > purge_last_started_at
                        AND purge_last_failed_at IS NULL
                        AND purge_last_failure_code IS NULL
                        AND updated_at = purge_last_started_at
                    )
                    OR (
                        purge_state = 'RETRY_WAIT'
                        AND purge_attempt_count >= 1
                        AND purge_next_attempt_at IS NOT NULL
                        AND purge_next_attempt_at > purge_last_failed_at
                        AND purge_lease_owner IS NULL
                        AND purge_lease_until IS NULL
                        AND purge_last_started_at IS NOT NULL
                        AND purge_last_failed_at IS NOT NULL
                        AND purge_last_failure_code = 'STORAGE_DELETE_FAILED'
                        AND updated_at = purge_last_failed_at
                    )
                )
            )
            OR (
                status = 'PURGED'
                AND current_version_id IS NULL
                AND replacement_candidate_version_id IS NULL
                AND deleted_at IS NOT NULL
                AND purge_after IS NOT NULL
                AND purged_at IS NOT NULL
                AND purged_at >= purge_after
                AND purge_state IS NULL
                AND purge_attempt_count IS NULL
                AND purge_next_attempt_at IS NULL
                AND purge_lease_owner IS NULL
                AND purge_lease_until IS NULL
                AND purge_last_started_at IS NULL
                AND purge_last_failed_at IS NULL
                AND purge_last_failure_code IS NULL
                AND updated_at = purged_at
            )
        );

-- 기존 알림 저장소의 중복 방지 규칙을 그대로 사용해 합치기 상태 알림을 추가한다.
ALTER TABLE account_notifications
    DROP CONSTRAINT chk_account_notifications_type,
    ADD CONSTRAINT chk_account_notifications_type CHECK (
        type IN (
            'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
            'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
            'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
            'COMPANY_MEMBERSHIP_INVITATION_RECEIVED',
            'COMPANY_MERGE_REQUEST_RECEIVED',
            'COMPANY_MERGE_REJECTED',
            'COMPANY_MERGE_APPEAL_RECEIVED',
            'COMPANY_MERGE_INQUIRY_RECEIVED',
            'COMPANY_MERGE_CLEANUP_STARTED'
        )
    );
