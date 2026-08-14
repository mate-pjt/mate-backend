-- 한 문서의 current를 유지한 채 교체 후보 한 건만 별도로 처리한다.
ALTER TABLE company_documents
    ADD COLUMN replacement_candidate_version_id UUID,
    ADD CONSTRAINT chk_company_documents_replacement_candidate
        CHECK (
            replacement_candidate_version_id IS NULL
            OR replacement_candidate_version_id <> current_version_id
        ),
    ADD CONSTRAINT fk_company_documents_replacement_candidate
        FOREIGN KEY (replacement_candidate_version_id, id)
        REFERENCES company_document_versions(id, document_id)
        ON DELETE RESTRICT
        DEFERRABLE INITIALLY DEFERRED;

-- replaces 관계도 다른 문서의 version을 가리킬 수 없도록 aggregate 내부로 제한한다.
ALTER TABLE company_document_versions
    ADD COLUMN managed_cleanup_pending BOOLEAN NOT NULL DEFAULT FALSE,
    DROP CONSTRAINT fk_company_document_versions_replaces,
    ADD CONSTRAINT fk_company_document_versions_replaces
        FOREIGN KEY (replaces_version_id, document_id)
        REFERENCES company_document_versions(id, document_id)
        ON DELETE RESTRICT
        DEFERRABLE INITIALLY DEFERRED;

-- 검증 거절 managed 객체는 다음 cleanup slice가 정확한 bucket/key/version으로 회수한다.
UPDATE company_document_versions
SET managed_cleanup_pending = TRUE
WHERE status = 'VERIFICATION_REJECTED';

-- 회사에 귀속된 ACTIVE 사업자등록증 series는 회사마다 한 건만 존재한다.
CREATE UNIQUE INDEX uq_company_documents_active_company_type
    ON company_documents(company_id, document_type)
    WHERE company_id IS NOT NULL AND status = 'ACTIVE';

-- Phase B의 원자적 current 전환에서 기존 managed version을 REPLACED로 보존할 수 있게 한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_status,
    DROP CONSTRAINT chk_company_document_versions_completion_lifecycle,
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
                'COMPANY_CONFIRMATION_REQUIRED',
                'VERIFIED',
                'REPLACED'
            )
        ),
    ADD CONSTRAINT chk_company_document_versions_replaced_activation
        CHECK (status <> 'REPLACED' OR activated_at IS NOT NULL),
    ADD CONSTRAINT chk_company_document_versions_managed_cleanup
        CHECK (
            status = 'VERIFICATION_REJECTED'
            OR managed_cleanup_pending = FALSE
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
                    status IN (
                        'OCR_SUCCEEDED',
                        'VERIFICATION_PENDING',
                        'COMPANY_CONFIRMATION_REQUIRED',
                        'VERIFIED',
                        'REPLACED'
                    )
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
