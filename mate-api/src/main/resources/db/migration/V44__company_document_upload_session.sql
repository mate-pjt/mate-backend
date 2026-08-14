-- V44: 회사 귀속 전 Account가 소유하는 사업자등록증 논리 문서 series를 보존한다.
CREATE TABLE company_documents (
    id UUID PRIMARY KEY,
    document_type VARCHAR(40) NOT NULL,
    owner_account_id BIGINT NOT NULL,
    company_id BIGINT,
    current_version_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    purge_after TIMESTAMPTZ,
    CONSTRAINT fk_company_documents_owner_account
        FOREIGN KEY (owner_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_documents_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_documents_type
        CHECK (document_type = 'BUSINESS_REGISTRATION'),
    CONSTRAINT chk_company_documents_status
        CHECK (status = 'ACTIVE'),
    CONSTRAINT chk_company_documents_lifecycle
        CHECK (
            status = 'ACTIVE'
            AND deleted_at IS NULL
            AND purge_after IS NULL
            AND updated_at >= created_at
        )
);

-- 회사 귀속 전 ACTIVE 사업자등록증 series는 Account마다 최대 한 건만 허용한다.
CREATE UNIQUE INDEX uq_company_documents_active_owner_type
    ON company_documents(owner_account_id, document_type)
    WHERE company_id IS NULL AND status = 'ACTIVE';

-- 업로드 요청 원문 metadata와 비공개 저장 위치, session 만료 경계를 문서 version별로 보존한다.
CREATE TABLE company_document_versions (
    id UUID PRIMARY KEY,
    document_id UUID NOT NULL,
    version_number INTEGER NOT NULL,
    replaces_version_id UUID,
    uploader_account_id BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    status VARCHAR(30) NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    declared_content_type VARCHAR(100) NOT NULL,
    declared_size_bytes BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    storage_bucket VARCHAR(255) NOT NULL,
    storage_key VARCHAR(512) NOT NULL,
    upload_url_issued_at TIMESTAMPTZ NOT NULL,
    upload_url_expires_at TIMESTAMPTZ NOT NULL,
    upload_session_expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_document_versions_id_document UNIQUE (id, document_id),
    CONSTRAINT uq_company_document_versions_document_number UNIQUE (document_id, version_number),
    CONSTRAINT uq_company_document_versions_uploader_idempotency UNIQUE (uploader_account_id, idempotency_key),
    CONSTRAINT uq_company_document_versions_storage_location UNIQUE (storage_bucket, storage_key),
    CONSTRAINT fk_company_document_versions_document
        FOREIGN KEY (document_id) REFERENCES company_documents(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_document_versions_replaces
        FOREIGN KEY (replaces_version_id) REFERENCES company_document_versions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_document_versions_uploader
        FOREIGN KEY (uploader_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_document_versions_number
        CHECK (version_number = 1 AND replaces_version_id IS NULL),
    CONSTRAINT chk_company_document_versions_status
        CHECK (status = 'UPLOAD_READY'),
    CONSTRAINT chk_company_document_versions_filename
        CHECK (
            original_filename = btrim(original_filename)
            AND original_filename <> ''
            AND original_filename !~ '[[:cntrl:]/\\]'
        ),
    CONSTRAINT chk_company_document_versions_content_type
        CHECK (declared_content_type IN ('application/pdf', 'image/jpeg', 'image/png')),
    CONSTRAINT chk_company_document_versions_size
        CHECK (declared_size_bytes BETWEEN 1 AND 10485760),
    CONSTRAINT chk_company_document_versions_sha256
        CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_document_versions_storage
        CHECK (
            btrim(storage_bucket) <> ''
            AND storage_key ~ '^quarantine/company-documents/[0-9]{4}/(0[1-9]|1[0-2])/[0-9a-f-]{36}/[0-9a-f-]{36}$'
            AND storage_key LIKE ('%/' || document_id::text || '/' || id::text)
        ),
    CONSTRAINT chk_company_document_versions_upload_lifecycle
        CHECK (
            status = 'UPLOAD_READY'
            AND upload_url_issued_at >= created_at
            AND upload_url_expires_at = LEAST(
                upload_url_issued_at + INTERVAL '10 minutes',
                upload_session_expires_at
            )
            AND upload_session_expires_at = created_at + INTERVAL '30 minutes'
            AND updated_at = upload_url_issued_at
        )
);

-- current version은 반드시 같은 document에 속하도록 복합 FK로 묶고 transaction 끝에서 검사한다.
ALTER TABLE company_documents
    ADD CONSTRAINT fk_company_documents_current_version
    FOREIGN KEY (current_version_id, id)
    REFERENCES company_document_versions(id, document_id)
    ON DELETE RESTRICT
    DEFERRABLE INITIALLY DEFERRED;
