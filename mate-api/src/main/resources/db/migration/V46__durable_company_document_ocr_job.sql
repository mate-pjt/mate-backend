-- V44의 초기 PENDING job을 보존한 채 실행 세대와 lease 이름을 worker 계약에 맞춘다.
ALTER TABLE company_document_ocr_jobs
    RENAME COLUMN generation TO processing_generation;

ALTER TABLE company_document_ocr_jobs
    RENAME COLUMN lease_token TO lease_owner;

ALTER TABLE company_document_ocr_jobs
    RENAME COLUMN lease_expires_at TO lease_until;

ALTER TABLE company_document_ocr_jobs
    RENAME COLUMN last_failure_code TO last_failure_category;

ALTER TABLE company_document_ocr_jobs
    DROP CONSTRAINT chk_company_document_ocr_jobs_status,
    DROP CONSTRAINT chk_company_document_ocr_jobs_lifecycle,
    DROP CONSTRAINT uq_company_document_ocr_jobs_version_checksum_generation,
    ALTER COLUMN next_attempt_at DROP NOT NULL,
    ADD COLUMN last_failure_retryable BOOLEAN,
    ADD COLUMN last_attempt_started_at TIMESTAMPTZ,
    ADD COLUMN engine VARCHAR(80),
    ADD COLUMN engine_version VARCHAR(120),
    ADD COLUMN model_version VARCHAR(120),
    ADD COLUMN result_digest CHAR(64),
    ADD COLUMN processed_at TIMESTAMPTZ,
    ADD COLUMN requested_by_account_id BIGINT,
    ADD COLUMN idempotency_key UUID,
    ADD CONSTRAINT uq_company_document_ocr_jobs_version_generation
        UNIQUE (version_id, processing_generation),
    ADD CONSTRAINT uq_company_document_ocr_jobs_result_identity
        UNIQUE (id, version_id, sha256, result_digest),
    ADD CONSTRAINT chk_company_document_ocr_jobs_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'SUCCEEDED', 'FAILED')),
    ADD CONSTRAINT chk_company_document_ocr_jobs_attempt_count
        CHECK (attempt_count BETWEEN 0 AND 4),
    ADD CONSTRAINT chk_company_document_ocr_jobs_failure_pair
        CHECK ((last_failure_category IS NULL) = (last_failure_retryable IS NULL)),
    ADD CONSTRAINT chk_company_document_ocr_jobs_failure_category
        CHECK (
            last_failure_category IS NULL
            OR last_failure_category IN (
                'UNREADABLE',
                'REQUIRED_FIELD_MISSING',
                'LOW_CONFIDENCE',
                'DAMAGED_FILE',
                'UNSUPPORTED_ACTUAL_TYPE',
                'CHECKSUM_MISMATCH',
                'PROCESSING_TIMEOUT',
                'ENGINE_UNAVAILABLE',
                'INTERNAL_ERROR',
                'UPSTREAM_UNAVAILABLE',
                'INVALID_RESPONSE'
            )
        ),
    ADD CONSTRAINT chk_company_document_ocr_jobs_result_digest
        CHECK (result_digest IS NULL OR result_digest ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT fk_company_document_ocr_jobs_requested_by_account
        FOREIGN KEY (requested_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_document_ocr_jobs_manual_request
        CHECK (
            (requested_by_account_id IS NULL) = (idempotency_key IS NULL)
            AND (
                (processing_generation = 1 AND requested_by_account_id IS NULL)
                OR (processing_generation >= 2 AND requested_by_account_id IS NOT NULL)
            )
        ),
    ADD CONSTRAINT chk_company_document_ocr_jobs_lifecycle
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
                    AND last_failure_category IS NULL
                    AND last_attempt_started_at IS NULL
                    AND engine IS NULL
                    AND engine_version IS NULL
                    AND model_version IS NULL
                    AND result_digest IS NULL
                    AND processed_at IS NULL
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
                    AND engine IS NULL
                    AND engine_version IS NULL
                    AND model_version IS NULL
                    AND result_digest IS NULL
                    AND processed_at IS NULL
                    AND updated_at = last_attempt_started_at
                )
                OR
                (
                    status = 'RETRY_WAIT'
                    AND attempt_count BETWEEN 1 AND 3
                    AND next_attempt_at IS NOT NULL
                    AND next_attempt_at > updated_at
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_failure_category IS NOT NULL
                    AND last_failure_retryable = TRUE
                    AND last_attempt_started_at IS NOT NULL
                    AND engine IS NULL
                    AND engine_version IS NULL
                    AND model_version IS NULL
                    AND result_digest IS NULL
                    AND processed_at IS NULL
                )
                OR
                (
                    status = 'SUCCEEDED'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_failure_category IS NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND engine IS NOT NULL
                    AND btrim(engine) <> ''
                    AND engine_version IS NOT NULL
                    AND btrim(engine_version) <> ''
                    AND model_version IS NOT NULL
                    AND btrim(model_version) <> ''
                    AND result_digest IS NOT NULL
                    AND processed_at IS NOT NULL
                    AND processed_at = updated_at
                )
                OR
                (
                    status = 'FAILED'
                    AND attempt_count BETWEEN 1 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_failure_category IS NOT NULL
                    AND last_attempt_started_at IS NOT NULL
                    AND engine IS NULL
                    AND engine_version IS NULL
                    AND model_version IS NULL
                    AND result_digest IS NULL
                    AND processed_at IS NOT NULL
                    AND processed_at = updated_at
                )
            )
        );

DROP INDEX idx_company_document_ocr_jobs_due;

-- 새 작업과 재시도 대기 작업만 예약시각 순으로 잠금 대기 없이 선점한다.
CREATE INDEX idx_company_document_ocr_jobs_due
    ON company_document_ocr_jobs(next_attempt_at, id)
    WHERE status IN ('PENDING', 'RETRY_WAIT');

-- lease가 만료된 실행은 만료시각 순으로 다른 worker가 회수한다.
CREATE INDEX idx_company_document_ocr_jobs_stale_lease
    ON company_document_ocr_jobs(lease_until, id)
    WHERE status = 'PROCESSING';

-- 같은 Account의 수동 OCR 재시도 멱등 키는 한 job에만 귀속된다.
CREATE UNIQUE INDEX uq_company_document_ocr_jobs_manual_idempotency
    ON company_document_ocr_jobs(requested_by_account_id, idempotency_key)
    WHERE requested_by_account_id IS NOT NULL;

-- OCR worker 상태와 사용자 polling 상태가 한 transaction에서 함께 이동하도록 version 상태를 확장한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_status,
    DROP CONSTRAINT chk_company_document_versions_completion_lifecycle,
    DROP CONSTRAINT chk_company_document_versions_storage,
    ADD COLUMN ocr_retry_expires_at TIMESTAMPTZ,
    ADD COLUMN quarantine_storage_bucket VARCHAR(255),
    ADD COLUMN quarantine_storage_key VARCHAR(512),
    ADD COLUMN quarantine_storage_version_id VARCHAR(1024),
    ADD COLUMN source_cleanup_pending BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT chk_company_document_versions_storage
        CHECK (
            btrim(storage_bucket) <> ''
            AND storage_key ~ '^(quarantine|managed)/company-documents/[0-9]{4}/(0[1-9]|1[0-2])/[0-9a-f-]{36}/[0-9a-f-]{36}$'
            AND storage_key LIKE ('%/' || document_id::text || '/' || id::text)
        ),
    ADD CONSTRAINT chk_company_document_versions_quarantine_storage
        CHECK (
            (
                quarantine_storage_bucket IS NULL
                AND quarantine_storage_key IS NULL
                AND quarantine_storage_version_id IS NULL
                AND source_cleanup_pending = FALSE
            )
            OR
            (
                btrim(quarantine_storage_bucket) <> ''
                AND quarantine_storage_key ~ '^quarantine/company-documents/[0-9]{4}/(0[1-9]|1[0-2])/[0-9a-f-]{36}/[0-9a-f-]{36}$'
                AND quarantine_storage_key LIKE ('%/' || document_id::text || '/' || id::text)
                AND btrim(quarantine_storage_version_id) <> ''
            )
        ),
    ADD CONSTRAINT chk_company_document_versions_status
        CHECK (
            status IN (
                'UPLOAD_READY',
                'OCR_PENDING',
                'OCR_PROCESSING',
                'OCR_RETRY_WAIT',
                'OCR_FAILED',
                'REUPLOAD_REQUIRED',
                'OCR_SUCCEEDED'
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
                    status = 'OCR_SUCCEEDED'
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
            )
        );

CREATE INDEX idx_company_document_versions_source_cleanup
    ON company_document_versions(updated_at, id)
    WHERE source_cleanup_pending = TRUE;

-- 적용된 사업자등록증 OCR 결과만 저장하며 전체 OCR text와 bounding box는 저장하지 않는다.
CREATE TABLE business_registration_ocr_results (
    id UUID PRIMARY KEY,
    ocr_job_id UUID NOT NULL,
    version_id UUID NOT NULL,
    sha256 CHAR(64) NOT NULL,
    business_number_normalized CHAR(10) NOT NULL,
    business_number_confidence NUMERIC(5, 4) NOT NULL,
    representative_name_normalized VARCHAR(100) NOT NULL,
    representative_name_confidence NUMERIC(5, 4) NOT NULL,
    opening_date_normalized CHAR(8) NOT NULL,
    opening_date_confidence NUMERIC(5, 4) NOT NULL,
    detected_content_type VARCHAR(100) NOT NULL,
    page_count INTEGER NOT NULL,
    engine VARCHAR(80) NOT NULL,
    engine_version VARCHAR(120) NOT NULL,
    model_version VARCHAR(120) NOT NULL,
    duration_ms BIGINT NOT NULL,
    result_digest CHAR(64) NOT NULL,
    extracted_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_business_registration_ocr_results_version UNIQUE (version_id),
    CONSTRAINT uq_business_registration_ocr_results_job UNIQUE (ocr_job_id),
    CONSTRAINT fk_business_registration_ocr_results_version_checksum
        FOREIGN KEY (version_id, sha256)
        REFERENCES company_document_versions(id, sha256)
        ON DELETE RESTRICT,
    CONSTRAINT fk_business_registration_ocr_results_job_identity
        FOREIGN KEY (ocr_job_id, version_id, sha256, result_digest)
        REFERENCES company_document_ocr_jobs(id, version_id, sha256, result_digest)
        ON DELETE RESTRICT
        DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT chk_business_registration_ocr_results_sha256
        CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_business_registration_ocr_results_business_number
        CHECK (business_number_normalized ~ '^[0-9]{10}$'),
    CONSTRAINT chk_business_registration_ocr_results_opening_date
        CHECK (opening_date_normalized ~ '^[0-9]{8}$'),
    CONSTRAINT chk_business_registration_ocr_results_confidence
        CHECK (
            business_number_confidence BETWEEN 0 AND 1
            AND representative_name_confidence BETWEEN 0 AND 1
            AND opening_date_confidence BETWEEN 0 AND 1
        ),
    CONSTRAINT chk_business_registration_ocr_results_document
        CHECK (
            btrim(representative_name_normalized) <> ''
            AND detected_content_type IN ('application/pdf', 'image/jpeg', 'image/png')
            AND page_count = 1
            AND btrim(engine) <> ''
            AND btrim(engine_version) <> ''
            AND btrim(model_version) <> ''
            AND duration_ms >= 0
            AND result_digest ~ '^[0-9a-f]{64}$'
            AND extracted_at = created_at
            AND updated_at = created_at
        )
);
