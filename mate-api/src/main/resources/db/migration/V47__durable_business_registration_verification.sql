-- V47: OCR 결과와 공식 검증 job을 직접 연결해 세 핵심값 이외의 원문 응답을 저장하지 않는다.
ALTER TABLE business_registration_ocr_results
    ADD CONSTRAINT uq_business_registration_ocr_results_identity
        UNIQUE (id, version_id);

-- 공식 검증 상태도 문서 polling 상태와 같은 row에서 원자적으로 전이한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_status,
    DROP CONSTRAINT chk_company_document_versions_completion_lifecycle,
    ADD COLUMN verification_retry_expires_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_company_document_versions_status
        CHECK (
            status IN (
                'UPLOAD_READY',
                'OCR_PENDING',
                'OCR_PROCESSING',
                'OCR_RETRY_WAIT',
                'OCR_FAILED',
                'REUPLOAD_REQUIRED',
                'OCR_SUCCEEDED',
                'VERIFICATION_PENDING',
                'VERIFICATION_FAILED',
                'VERIFICATION_REJECTED',
                'COMPANY_CONFIRMATION_REQUIRED'
            )
        ),
    ADD CONSTRAINT chk_company_document_versions_completion_lifecycle
        CHECK (
            upload_url_issued_at >= created_at
            AND upload_url_expires_at = LEAST(
                upload_url_issued_at + INTERVAL '10 minutes',
                upload_session_expires_at
            )
            AND upload_session_expires_at = created_at + INTERVAL '30 minutes'
            AND updated_at >= created_at
            AND (
                (
                    status = 'UPLOAD_READY'
                    AND confirmed_content_type IS NULL
                    AND confirmed_size_bytes IS NULL
                    AND storage_version_id IS NULL
                    AND storage_encryption IS NULL
                    AND storage_uploaded_at IS NULL
                    AND upload_confirmed_at IS NULL
                    AND failure_code IS NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NULL
                    AND quarantine_storage_key IS NULL
                    AND quarantine_storage_version_id IS NULL
                    AND source_cleanup_pending = FALSE
                    AND storage_key LIKE 'quarantine/company-documents/%'
                    AND updated_at = upload_url_issued_at
                )
                OR
                (
                    status IN ('OCR_PENDING', 'OCR_PROCESSING')
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND quarantine_storage_bucket = storage_bucket
                    AND quarantine_storage_key = storage_key
                    AND quarantine_storage_version_id = storage_version_id
                    AND source_cleanup_pending = FALSE
                    AND storage_key LIKE 'quarantine/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
                OR
                (
                    status IN ('OCR_SUCCEEDED', 'VERIFICATION_PENDING', 'COMPANY_CONFIRMATION_REQUIRED')
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND storage_key LIKE 'managed/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
                OR
                (
                    status = 'OCR_RETRY_WAIT'
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NOT NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND quarantine_storage_bucket = storage_bucket
                    AND quarantine_storage_key = storage_key
                    AND quarantine_storage_version_id = storage_version_id
                    AND source_cleanup_pending = FALSE
                    AND storage_key LIKE 'quarantine/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
                OR
                (
                    status = 'OCR_FAILED'
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NOT NULL
                    AND ocr_retry_expires_at IS NOT NULL
                    AND ocr_retry_expires_at = updated_at + INTERVAL '24 hours'
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND quarantine_storage_bucket = storage_bucket
                    AND quarantine_storage_key = storage_key
                    AND quarantine_storage_version_id = storage_version_id
                    AND source_cleanup_pending = FALSE
                    AND storage_key LIKE 'quarantine/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
                OR
                (
                    status = 'REUPLOAD_REQUIRED'
                    AND failure_code IS NOT NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND (
                        (
                            confirmed_content_type IS NULL
                            AND confirmed_size_bytes IS NULL
                            AND storage_version_id IS NULL
                            AND storage_encryption IS NULL
                            AND storage_uploaded_at IS NULL
                            AND upload_confirmed_at IS NULL
                            AND failure_code = 'UPLOAD_INTEGRITY_MISMATCH'
                            AND quarantine_storage_bucket IS NULL
                            AND quarantine_storage_key IS NULL
                            AND quarantine_storage_version_id IS NULL
                            AND source_cleanup_pending = FALSE
                            AND storage_key LIKE 'quarantine/company-documents/%'
                        )
                        OR
                        (
                            confirmed_content_type IS NOT NULL
                            AND confirmed_size_bytes IS NOT NULL
                            AND storage_version_id IS NOT NULL
                            AND storage_encryption IS NOT NULL
                            AND confirmed_content_type = declared_content_type
                            AND confirmed_size_bytes = declared_size_bytes
                            AND btrim(storage_version_id) <> ''
                            AND storage_encryption IN ('NONE', 'AES256')
                            AND storage_uploaded_at IS NOT NULL
                            AND upload_confirmed_at IS NOT NULL
                            AND quarantine_storage_bucket IS NOT NULL
                            AND quarantine_storage_key IS NOT NULL
                            AND quarantine_storage_version_id IS NOT NULL
                            AND quarantine_storage_bucket = storage_bucket
                            AND quarantine_storage_key = storage_key
                            AND quarantine_storage_version_id = storage_version_id
                            AND storage_key LIKE 'quarantine/company-documents/%'
                        )
                    )
                )
                OR
                (
                    status = 'VERIFICATION_FAILED'
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NOT NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NOT NULL
                    AND verification_retry_expires_at = updated_at + INTERVAL '24 hours'
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND storage_key LIKE 'managed/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
                OR
                (
                    status = 'VERIFICATION_REJECTED'
                    AND confirmed_content_type IS NOT NULL
                    AND confirmed_content_type = declared_content_type
                    AND confirmed_size_bytes IS NOT NULL
                    AND confirmed_size_bytes = declared_size_bytes
                    AND storage_version_id IS NOT NULL
                    AND btrim(storage_version_id) <> ''
                    AND storage_encryption IS NOT NULL
                    AND storage_encryption IN ('NONE', 'AES256')
                    AND storage_uploaded_at IS NOT NULL
                    AND upload_confirmed_at IS NOT NULL
                    AND failure_code IS NOT NULL
                    AND ocr_retry_expires_at IS NULL
                    AND verification_retry_expires_at IS NULL
                    AND quarantine_storage_bucket IS NOT NULL
                    AND quarantine_storage_key IS NOT NULL
                    AND quarantine_storage_version_id IS NOT NULL
                    AND storage_key LIKE 'managed/company-documents/%'
                    AND updated_at >= upload_confirmed_at
                )
            )
        );

CREATE INDEX idx_company_document_versions_verification_enqueue_recovery
    ON company_document_versions(updated_at, id)
    WHERE status = 'OCR_SUCCEEDED';

-- Spring worker만 이 table의 lease를 소유한다. 외부 요청·응답 원문과 service key 컬럼은 두지 않는다.
CREATE TABLE business_registration_verification_jobs (
    id UUID PRIMARY KEY,
    version_id UUID NOT NULL,
    ocr_result_id UUID NOT NULL,
    verification_generation INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_attempt_started_at TIMESTAMPTZ,
    last_failure_category VARCHAR(80),
    last_failure_retryable BOOLEAN,
    rejection_reason VARCHAR(80),
    result_digest CHAR(64),
    requested_by_account_id BIGINT,
    idempotency_key UUID,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_business_registration_verification_jobs_generation
        UNIQUE (ocr_result_id, verification_generation),
    CONSTRAINT uq_business_registration_verification_jobs_result_identity
        UNIQUE (id, version_id, ocr_result_id, result_digest),
    CONSTRAINT fk_business_registration_verification_jobs_ocr_result
        FOREIGN KEY (ocr_result_id, version_id)
        REFERENCES business_registration_ocr_results(id, version_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_business_registration_verification_jobs_requested_by_account
        FOREIGN KEY (requested_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_business_registration_verification_jobs_generation
        CHECK (verification_generation >= 1),
    CONSTRAINT chk_business_registration_verification_jobs_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'SUCCEEDED', 'REJECTED', 'FAILED')),
    CONSTRAINT chk_business_registration_verification_jobs_attempt_count
        CHECK (attempt_count BETWEEN 0 AND 4),
    CONSTRAINT chk_business_registration_verification_jobs_failure_pair
        CHECK ((last_failure_category IS NULL) = (last_failure_retryable IS NULL)),
    CONSTRAINT chk_business_registration_verification_jobs_failure_category
        CHECK (
            last_failure_category IS NULL
            OR last_failure_category IN (
                'NTS_UNAVAILABLE',
                'NTS_RATE_LIMITED',
                'NTS_INVALID_RESPONSE',
                'NARA_UNAVAILABLE',
                'NARA_RATE_LIMITED',
                'NARA_INVALID_RESPONSE',
                'PROCESSING_TIMEOUT',
                'INTERNAL_ERROR'
            )
        ),
    CONSTRAINT chk_business_registration_verification_jobs_rejection_reason
        CHECK (
            rejection_reason IS NULL
            OR rejection_reason IN ('NTS_AUTHENTICITY_MISMATCH', 'BUSINESS_NOT_ACTIVE')
        ),
    CONSTRAINT chk_business_registration_verification_jobs_result_digest
        CHECK (result_digest IS NULL OR result_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_business_registration_verification_jobs_manual_request
        CHECK (
            (requested_by_account_id IS NULL) = (idempotency_key IS NULL)
            AND (
                (verification_generation = 1 AND requested_by_account_id IS NULL)
                OR (verification_generation >= 2 AND requested_by_account_id IS NOT NULL)
            )
        ),
    CONSTRAINT chk_business_registration_verification_jobs_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'PENDING'
                    AND attempt_count = 0
                    AND next_attempt_at IS NOT NULL
                    AND next_attempt_at = created_at
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_attempt_started_at IS NULL
                    AND last_failure_category IS NULL
                    AND rejection_reason IS NULL
                    AND result_digest IS NULL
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
                    AND lease_until > last_attempt_started_at
                    AND last_failure_category IS NULL
                    AND rejection_reason IS NULL
                    AND result_digest IS NULL
                    AND completed_at IS NULL
                    AND updated_at = last_attempt_started_at
                )
                OR
                (
                    status = 'RETRY_WAIT'
                    AND attempt_count BETWEEN 1 AND 3
                    AND next_attempt_at IS NOT NULL
                    AND next_attempt_at = updated_at + CASE attempt_count
                        WHEN 1 THEN INTERVAL '5 seconds'
                        WHEN 2 THEN INTERVAL '10 seconds'
                        WHEN 3 THEN INTERVAL '15 seconds'
                    END
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NOT NULL
                    AND last_failure_retryable = TRUE
                    AND rejection_reason IS NULL
                    AND result_digest IS NULL
                    AND completed_at IS NULL
                )
                OR
                (
                    status = 'SUCCEEDED'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NULL
                    AND rejection_reason IS NULL
                    AND result_digest IS NOT NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'REJECTED'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NULL
                    AND rejection_reason IS NOT NULL
                    AND result_digest IS NOT NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'FAILED'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NOT NULL
                    AND last_failure_retryable = TRUE
                    AND rejection_reason IS NULL
                    AND result_digest IS NULL
                    AND completed_at IS NOT NULL
                    AND completed_at = updated_at
                )
            )
        )
);

CREATE INDEX idx_business_registration_verification_jobs_due
    ON business_registration_verification_jobs(next_attempt_at, id)
    WHERE status IN ('PENDING', 'RETRY_WAIT');

CREATE INDEX idx_business_registration_verification_jobs_stale_lease
    ON business_registration_verification_jobs(lease_until, id)
    WHERE status = 'PROCESSING';

CREATE UNIQUE INDEX uq_business_registration_verification_jobs_active_ocr_result
    ON business_registration_verification_jobs(ocr_result_id)
    WHERE status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT');

CREATE UNIQUE INDEX uq_business_registration_verification_jobs_manual_idempotency
    ON business_registration_verification_jobs(requested_by_account_id, idempotency_key)
    WHERE requested_by_account_id IS NOT NULL;

-- 회사 등록 제안에 필요한 정규화 값과 공식 판정 code만 저장한다.
CREATE TABLE business_registration_verification_results (
    id UUID PRIMARY KEY,
    verification_job_id UUID NOT NULL,
    version_id UUID NOT NULL,
    ocr_result_id UUID NOT NULL,
    outcome VARCHAR(20) NOT NULL,
    result_digest CHAR(64) NOT NULL,
    nts_authenticity_status VARCHAR(20) NOT NULL,
    nts_authenticity_code VARCHAR(20) NOT NULL,
    nts_authenticity_checked_at TIMESTAMPTZ NOT NULL,
    nts_business_status VARCHAR(20),
    nts_business_status_code VARCHAR(20),
    nts_business_status_checked_at TIMESTAMPTZ,
    rejection_reason VARCHAR(80),
    nara_lookup_status VARCHAR(20) NOT NULL,
    nara_checked_at TIMESTAMPTZ,
    proposed_company_name VARCHAR(200),
    proposed_representative_name VARCHAR(100),
    proposed_phone_number VARCHAR(30),
    proposed_base_address VARCHAR(500),
    proposed_detail_address VARCHAR(500),
    primary_industry_id BIGINT,
    primary_nara_industry_code VARCHAR(20),
    primary_source_industry_name VARCHAR(200),
    primary_resolved_industry_name VARCHAR(200),
    proposal_source VARCHAR(30),
    proposal_revision INTEGER,
    verified_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_business_registration_verification_results_version UNIQUE (version_id),
    CONSTRAINT uq_business_registration_verification_results_job UNIQUE (verification_job_id),
    CONSTRAINT fk_business_registration_verification_results_job_identity
        FOREIGN KEY (verification_job_id, version_id, ocr_result_id, result_digest)
        REFERENCES business_registration_verification_jobs(id, version_id, ocr_result_id, result_digest)
        ON DELETE RESTRICT
        DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT fk_business_registration_verification_results_primary_industry
        FOREIGN KEY (primary_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT chk_business_registration_verification_results_outcome
        CHECK (outcome IN ('ACCEPTED', 'REJECTED')),
    CONSTRAINT chk_business_registration_verification_results_digest
        CHECK (result_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_business_registration_verification_results_nts
        CHECK (
            nts_authenticity_status IN ('MATCHED', 'MISMATCHED')
            AND btrim(nts_authenticity_code) <> ''
            AND (
                (
                    nts_authenticity_status = 'MATCHED'
                    AND nts_business_status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')
                    AND nts_business_status_code IS NOT NULL
                    AND btrim(nts_business_status_code) <> ''
                    AND nts_business_status_checked_at IS NOT NULL
                )
                OR
                (
                    nts_authenticity_status = 'MISMATCHED'
                    AND nts_business_status IS NULL
                    AND nts_business_status_code IS NULL
                    AND nts_business_status_checked_at IS NULL
                )
            )
        ),
    CONSTRAINT chk_business_registration_verification_results_nara
        CHECK (
            nara_lookup_status IN ('REGISTERED', 'NOT_REGISTERED', 'SKIPPED')
            AND (
                (
                    nara_lookup_status = 'REGISTERED'
                    AND nara_checked_at IS NOT NULL
                    AND proposal_source = 'NARA'
                    AND proposal_revision = 1
                )
                OR
                (
                    nara_lookup_status = 'NOT_REGISTERED'
                    AND nara_checked_at IS NOT NULL
                    AND proposal_source = 'USER_REQUIRED'
                    AND proposal_revision = 1
                    AND proposed_company_name IS NULL
                    AND proposed_representative_name IS NULL
                    AND proposed_phone_number IS NULL
                    AND proposed_base_address IS NULL
                    AND proposed_detail_address IS NULL
                    AND primary_industry_id IS NULL
                    AND primary_nara_industry_code IS NULL
                    AND primary_source_industry_name IS NULL
                    AND primary_resolved_industry_name IS NULL
                )
                OR
                (
                    nara_lookup_status = 'SKIPPED'
                    AND nara_checked_at IS NULL
                    AND proposal_source IS NULL
                    AND proposal_revision IS NULL
                    AND proposed_company_name IS NULL
                    AND proposed_representative_name IS NULL
                    AND proposed_phone_number IS NULL
                    AND proposed_base_address IS NULL
                    AND proposed_detail_address IS NULL
                    AND primary_industry_id IS NULL
                    AND primary_nara_industry_code IS NULL
                    AND primary_source_industry_name IS NULL
                    AND primary_resolved_industry_name IS NULL
                )
            )
        ),
    CONSTRAINT chk_business_registration_verification_results_primary_industry
        CHECK (
            (primary_industry_id IS NULL)
            = (primary_nara_industry_code IS NULL)
            AND (primary_industry_id IS NULL)
            = (primary_resolved_industry_name IS NULL)
            AND (primary_source_industry_name IS NULL OR primary_industry_id IS NOT NULL)
        ),
    CONSTRAINT chk_business_registration_verification_results_proposal_values
        CHECK (
            (proposed_company_name IS NULL OR btrim(proposed_company_name) <> '')
            AND (proposed_representative_name IS NULL OR btrim(proposed_representative_name) <> '')
            AND (proposed_phone_number IS NULL OR btrim(proposed_phone_number) <> '')
            AND (proposed_base_address IS NULL OR btrim(proposed_base_address) <> '')
            AND (proposed_detail_address IS NULL OR btrim(proposed_detail_address) <> '')
        ),
    CONSTRAINT chk_business_registration_verification_results_lifecycle
        CHECK (
            verified_at = created_at
            AND updated_at = created_at
            AND (
                (
                    outcome = 'ACCEPTED'
                    AND nts_authenticity_status = 'MATCHED'
                    AND nts_business_status = 'ACTIVE'
                    AND rejection_reason IS NULL
                    AND nara_lookup_status IN ('REGISTERED', 'NOT_REGISTERED')
                )
                OR
                (
                    outcome = 'REJECTED'
                    AND rejection_reason IN ('NTS_AUTHENTICITY_MISMATCH', 'BUSINESS_NOT_ACTIVE')
                    AND nara_lookup_status = 'SKIPPED'
                    AND (
                        (rejection_reason = 'NTS_AUTHENTICITY_MISMATCH' AND nts_authenticity_status = 'MISMATCHED')
                        OR
                        (
                            rejection_reason = 'BUSINESS_NOT_ACTIVE'
                            AND nts_authenticity_status = 'MATCHED'
                            AND nts_business_status IN ('SUSPENDED', 'CLOSED')
                        )
                    )
                )
            )
        )
);

-- 나라장터 등록 순서와 exact industry master mapping 결과만 보존한다.
CREATE TABLE business_registration_verification_industry_matches (
    id UUID PRIMARY KEY,
    verification_result_id UUID NOT NULL,
    registration_order INTEGER NOT NULL,
    nara_industry_code VARCHAR(20) NOT NULL,
    nara_source_industry_name VARCHAR(200),
    resolved_industry_name VARCHAR(200),
    industry_id BIGINT,
    mapping_status VARCHAR(20) NOT NULL,
    nara_representative BOOLEAN NOT NULL,
    is_primary BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_business_registration_verification_industry_order
        UNIQUE (verification_result_id, registration_order),
    CONSTRAINT fk_business_registration_verification_industry_result
        FOREIGN KEY (verification_result_id)
        REFERENCES business_registration_verification_results(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_business_registration_verification_industry_master
        FOREIGN KEY (industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT chk_business_registration_verification_industry_order
        CHECK (registration_order >= 1),
    CONSTRAINT chk_business_registration_verification_industry_source
        CHECK (
            btrim(nara_industry_code) <> ''
            AND (nara_source_industry_name IS NULL OR btrim(nara_source_industry_name) <> '')
            AND (resolved_industry_name IS NULL OR btrim(resolved_industry_name) <> '')
        ),
    CONSTRAINT chk_business_registration_verification_industry_mapping
        CHECK (
            mapping_status IN ('MATCHED', 'UNMATCHED', 'INACTIVE')
            AND (
                (mapping_status = 'MATCHED' AND industry_id IS NOT NULL AND resolved_industry_name IS NOT NULL)
                OR (
                    mapping_status IN ('UNMATCHED', 'INACTIVE')
                    AND industry_id IS NULL
                    AND resolved_industry_name IS NULL
                )
            )
            AND (is_primary = FALSE OR mapping_status = 'MATCHED')
        )
);

CREATE UNIQUE INDEX uq_business_registration_verification_industry_primary
    ON business_registration_verification_industry_matches(verification_result_id)
    WHERE is_primary = TRUE;
