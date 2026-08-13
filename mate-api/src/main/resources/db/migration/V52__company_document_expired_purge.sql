-- 30일 보존이 끝난 회사 문서의 객체와 상세 metadata를 durable lease로 purge한다.
ALTER TABLE company_documents
    ALTER COLUMN current_version_id DROP NOT NULL,
    ADD COLUMN purged_at TIMESTAMPTZ,
    ADD COLUMN purge_state VARCHAR(20),
    ADD COLUMN purge_attempt_count INTEGER,
    ADD COLUMN purge_next_attempt_at TIMESTAMPTZ,
    ADD COLUMN purge_lease_owner UUID,
    ADD COLUMN purge_lease_until TIMESTAMPTZ,
    ADD COLUMN purge_last_started_at TIMESTAMPTZ,
    ADD COLUMN purge_last_failed_at TIMESTAMPTZ,
    ADD COLUMN purge_last_failure_code VARCHAR(40);

-- V50에서 이미 삭제된 문서도 같은 만료 시각부터 purge할 수 있게 backfill한다.
UPDATE company_documents
SET purge_state = 'PENDING',
    purge_attempt_count = 0,
    purge_next_attempt_at = purge_after
WHERE status = 'DELETED';

ALTER TABLE company_documents
    DROP CONSTRAINT chk_company_documents_status,
    DROP CONSTRAINT chk_company_documents_lifecycle,
    ADD CONSTRAINT chk_company_documents_status
        CHECK (status IN ('ACTIVE', 'DELETED', 'PURGED')),
    ADD CONSTRAINT chk_company_documents_purge_state
        CHECK (purge_state IS NULL OR purge_state IN ('PENDING', 'PROCESSING', 'RETRY_WAIT')),
    ADD CONSTRAINT chk_company_documents_purge_attempt_count
        CHECK (purge_attempt_count IS NULL OR purge_attempt_count >= 0),
    ADD CONSTRAINT chk_company_documents_purge_failure_code
        CHECK (
            purge_last_failure_code IS NULL
            OR purge_last_failure_code = 'STORAGE_DELETE_FAILED'
        ),
    ADD CONSTRAINT chk_company_documents_lifecycle
        CHECK (
            (
                status = 'ACTIVE'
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
            OR
            (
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
                AND purge_after = deleted_at + INTERVAL '30 days'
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
                    OR
                    (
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
                    OR
                    (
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
            OR
            (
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

CREATE INDEX idx_company_documents_purge_due
    ON company_documents(purge_next_attempt_at, id)
    WHERE status = 'DELETED' AND purge_state IN ('PENDING', 'RETRY_WAIT');

CREATE INDEX idx_company_documents_purge_stale_lease
    ON company_documents(purge_lease_until, id)
    WHERE status = 'DELETED' AND purge_state = 'PROCESSING';

-- 문서 상세가 파기된 뒤에도 회사 검증 시각과 VERIFIED 상태는 유지한다.
ALTER TABLE companies
    ADD COLUMN verification_evidence_purged_at TIMESTAMPTZ,
    DROP CONSTRAINT chk_companies_verification_lifecycle,
    ADD CONSTRAINT chk_companies_verification_lifecycle
        CHECK (
            (
                verification_status = 'LEGACY'
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
                AND verification_evidence_purged_at IS NULL
            )
            OR
            (
                verification_status = 'VERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND opening_date IS NOT NULL
                AND verified_at IS NOT NULL
                AND verified_at >= created_at
                AND (
                    (
                        verified_by_document_version_id IS NOT NULL
                        AND verification_evidence_purged_at IS NULL
                    )
                    OR
                    (
                        verified_by_document_version_id IS NULL
                        AND verification_evidence_purged_at IS NOT NULL
                        AND verification_evidence_purged_at >= verified_at
                    )
                )
            )
        );

-- legacy VERIFIED, 문서 근거 VERIFIED, 증빙 파기 VERIFIED 세 상태를 명시적으로 구분한다.
ALTER TABLE business_identities
    ADD COLUMN verification_evidence_purged_at TIMESTAMPTZ,
    DROP CONSTRAINT chk_business_identities_lifecycle,
    ADD CONSTRAINT chk_business_identities_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'UNVERIFIED'
                    AND verified_company_id IS NULL
                    AND verified_document_version_id IS NULL
                    AND verified_at IS NULL
                    AND verification_evidence_purged_at IS NULL
                )
                OR
                (
                    status = 'VERIFIED'
                    AND verified_company_id IS NOT NULL
                    AND (
                        (
                            verified_document_version_id IS NULL
                            AND verified_at IS NULL
                            AND verification_evidence_purged_at IS NULL
                        )
                        OR
                        (
                            verified_document_version_id IS NOT NULL
                            AND verified_at IS NOT NULL
                            AND verified_at >= created_at
                            AND verification_evidence_purged_at IS NULL
                        )
                        OR
                        (
                            verified_document_version_id IS NULL
                            AND verified_at IS NOT NULL
                            AND verified_at >= created_at
                            AND verification_evidence_purged_at IS NOT NULL
                            AND verification_evidence_purged_at >= verified_at
                        )
                    )
                )
            )
        );
