-- V45: 업로드 완료 HEAD 검증 결과와 이후 OCR이 읽을 불변 object version을 문서 version에 고정한다.
ALTER TABLE company_document_versions
    DROP CONSTRAINT chk_company_document_versions_status,
    DROP CONSTRAINT chk_company_document_versions_upload_lifecycle;

ALTER TABLE company_document_versions
    ADD COLUMN confirmed_content_type VARCHAR(100),
    ADD COLUMN confirmed_size_bytes BIGINT,
    ADD COLUMN storage_version_id VARCHAR(1024),
    ADD COLUMN storage_encryption VARCHAR(20),
    ADD COLUMN storage_uploaded_at TIMESTAMPTZ,
    ADD COLUMN upload_confirmed_at TIMESTAMPTZ,
    ADD COLUMN failure_code VARCHAR(80),
    ADD CONSTRAINT chk_company_document_versions_status
        CHECK (status IN ('UPLOAD_READY', 'OCR_PENDING', 'REUPLOAD_REQUIRED')),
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
                    AND updated_at = upload_url_issued_at
                )
                OR
                (
                    status = 'OCR_PENDING'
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
                    AND updated_at = upload_confirmed_at
                )
                OR
                (
                    status = 'REUPLOAD_REQUIRED'
                    AND confirmed_content_type IS NULL
                    AND confirmed_size_bytes IS NULL
                    AND storage_version_id IS NULL
                    AND storage_encryption IS NULL
                    AND storage_uploaded_at IS NULL
                    AND upload_confirmed_at IS NULL
                    AND failure_code IS NOT NULL
                    AND failure_code = 'UPLOAD_INTEGRITY_MISMATCH'
                    AND updated_at >= upload_url_issued_at
                )
            )
        );

-- OCR job checksum은 대상 version의 선언 checksum과 반드시 같은 값만 참조할 수 있다.
ALTER TABLE company_document_versions
    ADD CONSTRAINT uq_company_document_versions_id_sha256 UNIQUE (id, sha256);

-- HEAD 검증과 같은 transaction에서 생성되어 유실 없이 OCR worker가 claim할 durable job이다.
CREATE TABLE company_document_ocr_jobs (
    id UUID PRIMARY KEY,
    version_id UUID NOT NULL,
    sha256 CHAR(64) NOT NULL,
    generation INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    lease_token UUID,
    lease_expires_at TIMESTAMPTZ,
    last_failure_code VARCHAR(80),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_document_ocr_jobs_version_checksum_generation UNIQUE (version_id, sha256, generation),
    CONSTRAINT fk_company_document_ocr_jobs_version_checksum
        FOREIGN KEY (version_id, sha256) REFERENCES company_document_versions(id, sha256) ON DELETE RESTRICT,
    CONSTRAINT chk_company_document_ocr_jobs_generation CHECK (generation >= 1),
    CONSTRAINT chk_company_document_ocr_jobs_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_document_ocr_jobs_status CHECK (status = 'PENDING'),
    CONSTRAINT chk_company_document_ocr_jobs_lifecycle
        CHECK (
            attempt_count = 0
            AND next_attempt_at = created_at
            AND lease_token IS NULL
            AND lease_expires_at IS NULL
            AND last_failure_code IS NULL
            AND updated_at = created_at
        )
);

-- OCR worker는 처리 가능한 작업을 시각 순서로 claim하므로 상태·예약시각 순서를 인덱싱한다.
CREATE INDEX idx_company_document_ocr_jobs_due
    ON company_document_ocr_jobs(status, next_attempt_at, id);
