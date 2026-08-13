-- V47 회사 제안값을 손실 없이 확정할 수 있도록 기존 회사 컬럼을 넓히고 검증 근거를 분리한다.
-- 기존 회사는 문서 검증 회사로 오인되지 않도록 LEGACY로 backfill한다.
ALTER TABLE companies
    ALTER COLUMN company_name TYPE VARCHAR(200),
    ALTER COLUMN representative_name TYPE VARCHAR(100),
    ALTER COLUMN base_address TYPE VARCHAR(500),
    ALTER COLUMN detail_address TYPE VARCHAR(500),
    ADD COLUMN phone VARCHAR(30),
    ADD COLUMN opening_date DATE,
    ADD COLUMN verification_status VARCHAR(20),
    ADD COLUMN verified_at TIMESTAMPTZ,
    ADD COLUMN verified_by_document_version_id UUID;

UPDATE companies
SET verification_status = 'LEGACY'
WHERE verification_status IS NULL;

ALTER TABLE companies
    ALTER COLUMN verification_status SET NOT NULL,
    ADD CONSTRAINT chk_companies_verification_status
        CHECK (verification_status IN ('LEGACY', 'VERIFIED')),
    ADD CONSTRAINT chk_companies_verification_lifecycle
        CHECK (
            (
                verification_status = 'LEGACY'
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
            )
            OR
            (
                verification_status = 'VERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND opening_date IS NOT NULL
                AND verified_at IS NOT NULL
                AND verified_at >= created_at
                AND verified_by_document_version_id IS NOT NULL
            )
        ),
    ADD CONSTRAINT fk_companies_verified_document_version
        FOREIGN KEY (verified_by_document_version_id)
        REFERENCES company_document_versions(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT uq_companies_verified_document_version
        UNIQUE (verified_by_document_version_id),
    ADD CONSTRAINT uq_companies_registration_identity
        UNIQUE (id, business_number);

-- 회사 등록 멱등 결과가 최초 ADMIN과 회사를 하나의 식별자로 참조할 수 있게 한다.
ALTER TABLE company_memberships
    ADD CONSTRAINT uq_company_memberships_registration_identity
        UNIQUE (id, account_id, company_id);

-- 기존 업종은 주력으로 추정하지 않는다. 신규 회사만 확인된 업종 한 건을 주력으로 저장한다.
ALTER TABLE company_industries
    ADD COLUMN is_primary BOOLEAN;

UPDATE company_industries
SET is_primary = FALSE
WHERE is_primary IS NULL;

ALTER TABLE company_industries
    ALTER COLUMN is_primary SET DEFAULT FALSE,
    ALTER COLUMN is_primary SET NOT NULL;

CREATE UNIQUE INDEX uq_company_industries_active_primary
    ON company_industries(company_id)
    WHERE is_primary = TRUE AND deleted_at IS NULL;

-- 등록 제안 ID와 current version을 함께 참조해 stale proposal 확정을 방지한다.
ALTER TABLE business_registration_verification_results
    ADD CONSTRAINT uq_business_registration_verification_results_proposal_version
        UNIQUE (id, version_id);

-- 회사 등록 transaction이 current version을 VERIFIED로 전환할 수 있도록 V46 상태 제약을 확장한다.
-- 나머지 업로드/OCR/검증 상태의 lifecycle 조건은 V45와 동일하게 유지한다.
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
                'VERIFIED'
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
                    status IN ('OCR_SUCCEEDED', 'VERIFICATION_PENDING', 'COMPANY_CONFIRMATION_REQUIRED', 'VERIFIED')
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

-- 사업자번호 선점과 기존 회사 충돌을 company 생성 전에도 직렬화하는 aggregate다.
CREATE TABLE business_identities (
    business_number CHAR(10) PRIMARY KEY,
    status VARCHAR(20) NOT NULL,
    verified_company_id BIGINT UNIQUE,
    verified_document_version_id UUID UNIQUE,
    verified_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_business_identities_verified_company_number
        UNIQUE (verified_company_id, business_number),
    CONSTRAINT fk_business_identities_verified_company_number
        FOREIGN KEY (verified_company_id, business_number)
        REFERENCES companies(id, business_number)
        ON DELETE RESTRICT,
    CONSTRAINT fk_business_identities_verified_document_version
        FOREIGN KEY (verified_document_version_id) REFERENCES company_document_versions(id) ON DELETE RESTRICT,
    CONSTRAINT chk_business_identities_business_number
        CHECK (business_number ~ '^[0-9]{10}$'),
    CONSTRAINT chk_business_identities_status
        CHECK (status IN ('UNVERIFIED', 'VERIFIED')),
    CONSTRAINT chk_business_identities_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'UNVERIFIED'
                    AND verified_company_id IS NULL
                    AND verified_document_version_id IS NULL
                    AND verified_at IS NULL
                )
                OR
                (
                    status = 'VERIFIED'
                    AND verified_company_id IS NOT NULL
                    AND (
                        (
                            verified_document_version_id IS NULL
                            AND verified_at IS NULL
                        )
                        OR
                        (
                            verified_document_version_id IS NOT NULL
                            AND verified_at IS NOT NULL
                            AND verified_at >= created_at
                        )
                    )
                )
            )
        )
);

-- 기존 회사는 누군가 번호-only 또는 문서 업로드로 다시 선점하지 못하도록 VERIFIED identity로 backfill한다.
-- 문서 검증 근거가 없는 legacy 회사이므로 verified_document_version_id와 verified_at은 비워 둔다.
INSERT INTO business_identities (
    business_number,
    status,
    verified_company_id,
    verified_document_version_id,
    verified_at,
    created_at,
    updated_at
)
SELECT
    business_number,
    'VERIFIED',
    id,
    NULL,
    NULL,
    created_at,
    GREATEST(created_at, updated_at)
FROM companies;

-- 번호-only 연결은 회사 membership과 분리해 이력으로 남기고 Account당 ACTIVE 한 건만 허용한다.
CREATE TABLE account_business_connections (
    id UUID PRIMARY KEY,
    account_id BIGINT NOT NULL,
    business_number CHAR(10) NOT NULL,
    status VARCHAR(20) NOT NULL,
    source VARCHAR(30) NOT NULL,
    connected_at TIMESTAMPTZ NOT NULL,
    claimed_at TIMESTAMPTZ,
    cleared_at TIMESTAMPTZ,
    clear_reason VARCHAR(50),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_account_business_connections_request_identity
        UNIQUE (id, account_id, business_number),
    CONSTRAINT fk_account_business_connections_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_account_business_connections_identity
        FOREIGN KEY (business_number) REFERENCES business_identities(business_number) ON DELETE RESTRICT,
    CONSTRAINT chk_account_business_connections_status
        CHECK (status IN ('ACTIVE', 'CLAIMED', 'CLEARED')),
    CONSTRAINT chk_account_business_connections_source
        CHECK (source IN ('NUMBER_ONLY', 'DOCUMENT_UPLOAD')),
    CONSTRAINT chk_account_business_connections_clear_reason
        CHECK (
            clear_reason IS NULL
            OR clear_reason IN ('USER_DISCONNECTED', 'COMPANY_VERIFIED_BY_OTHER_ACCOUNT')
        ),
    CONSTRAINT chk_account_business_connections_lifecycle
        CHECK (
            connected_at = created_at
            AND updated_at >= created_at
            AND (
                (
                    status = 'ACTIVE'
                    AND source = 'NUMBER_ONLY'
                    AND claimed_at IS NULL
                    AND cleared_at IS NULL
                    AND clear_reason IS NULL
                    AND updated_at = connected_at
                )
                OR
                (
                    status = 'CLAIMED'
                    AND claimed_at IS NOT NULL
                    AND claimed_at >= connected_at
                    AND cleared_at IS NULL
                    AND clear_reason IS NULL
                    AND updated_at = claimed_at
                )
                OR
                (
                    status = 'CLEARED'
                    AND source = 'NUMBER_ONLY'
                    AND claimed_at IS NULL
                    AND cleared_at IS NOT NULL
                    AND cleared_at >= connected_at
                    AND clear_reason IS NOT NULL
                    AND updated_at = cleared_at
                )
            )
        )
);

CREATE UNIQUE INDEX uq_account_business_connections_active_account
    ON account_business_connections(account_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_account_business_connections_identity_status
    ON account_business_connections(business_number, status, id);

-- 여러 멱등 키가 같은 ACTIVE connection을 재사용할 수 있으므로 요청 이력은 connection과 분리한다.
CREATE TABLE account_business_connection_requests (
    account_id BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    business_number CHAR(10) NOT NULL,
    request_digest CHAR(64) NOT NULL,
    connection_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_account_business_connection_requests
        PRIMARY KEY (account_id, idempotency_key),
    CONSTRAINT fk_account_business_connection_requests_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_account_business_connection_requests_identity
        FOREIGN KEY (business_number) REFERENCES business_identities(business_number) ON DELETE RESTRICT,
    CONSTRAINT fk_account_business_connection_requests_connection
        FOREIGN KEY (connection_id, account_id, business_number)
        REFERENCES account_business_connections(id, account_id, business_number)
        ON DELETE RESTRICT,
    CONSTRAINT chk_account_business_connection_requests_digest
        CHECK (request_digest ~ '^[0-9a-f]{64}$')
);

-- connection에서 파생된 추천 값만 저장한다. 사용자 직접 설정과 분리되어 connection 종료 시 독립 삭제된다.
-- 현재 enrichment는 업종만 채우며 지역 관련 컬럼은 이후 정식 매핑을 위해 nullable로 유지한다.
CREATE TABLE account_business_connection_filter_contexts (
    connection_id UUID PRIMARY KEY,
    primary_industry_id BIGINT NOT NULL,
    source_industry_code VARCHAR(20) NOT NULL,
    source_industry_name VARCHAR(200),
    region_code VARCHAR(20),
    source_region_code VARCHAR(20),
    enriched_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_account_business_connection_filter_contexts_connection
        FOREIGN KEY (connection_id) REFERENCES account_business_connections(id) ON DELETE CASCADE,
    CONSTRAINT fk_account_business_connection_filter_contexts_industry
        FOREIGN KEY (primary_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT chk_account_business_connection_filter_contexts_industry
        CHECK (
            btrim(source_industry_code) <> ''
            AND (source_industry_name IS NULL OR btrim(source_industry_name) <> '')
        ),
    CONSTRAINT chk_account_business_connection_filter_contexts_region
        CHECK (
            (region_code IS NULL) = (source_region_code IS NULL)
            AND (region_code IS NULL OR btrim(region_code) <> '')
            AND (source_region_code IS NULL OR btrim(source_region_code) <> '')
        ),
    CONSTRAINT chk_account_business_connection_filter_contexts_lifecycle
        CHECK (
            enriched_at = created_at
            AND updated_at >= created_at
        )
);

-- 번호-only 연결 생성과 같은 transaction에서 만들어지는 durable 나라장터 enrichment job이다.
-- connection이 종료되면 CANCELLED로 전환해 늦은 worker 결과가 filter context를 되살리지 못하게 한다.
CREATE TABLE account_business_connection_enrichment_jobs (
    id UUID PRIMARY KEY,
    connection_id UUID NOT NULL UNIQUE,
    status VARCHAR(20) NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_attempt_at TIMESTAMPTZ,
    lease_owner UUID,
    lease_until TIMESTAMPTZ,
    last_attempt_started_at TIMESTAMPTZ,
    last_failure_category VARCHAR(80),
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_account_business_connection_enrichment_jobs_connection
        FOREIGN KEY (connection_id) REFERENCES account_business_connections(id) ON DELETE RESTRICT,
    CONSTRAINT chk_account_business_connection_enrichment_jobs_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'RETRY_WAIT', 'SUCCEEDED', 'FAILED', 'CANCELLED')),
    CONSTRAINT chk_account_business_connection_enrichment_jobs_attempt_count
        CHECK (attempt_count BETWEEN 0 AND 4),
    CONSTRAINT chk_connection_enrichment_jobs_failure_category
        CHECK (
            last_failure_category IS NULL
            OR last_failure_category IN (
                'NARA_UNAVAILABLE',
                'NARA_RATE_LIMITED',
                'NARA_INVALID_RESPONSE',
                'PROCESSING_TIMEOUT',
                'INTERNAL_ERROR'
            )
        ),
    CONSTRAINT chk_account_business_connection_enrichment_jobs_lifecycle
        CHECK (
            updated_at >= created_at
            AND (
                (
                    status = 'PENDING'
                    AND attempt_count = 0
                    AND next_attempt_at = created_at
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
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
                    AND lease_until > last_attempt_started_at
                    AND last_failure_category IS NULL
                    AND completed_at IS NULL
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
                    AND last_attempt_started_at IS NOT NULL
                    AND last_failure_category IS NOT NULL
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
                    AND completed_at = updated_at
                )
                OR
                (
                    status = 'CANCELLED'
                    AND attempt_count BETWEEN 0 AND 4
                    AND next_attempt_at IS NULL
                    AND lease_owner IS NULL
                    AND lease_until IS NULL
                    AND last_failure_category IS NULL
                    AND completed_at = updated_at
                )
            )
        )
);

CREATE INDEX idx_account_business_connection_enrichment_jobs_due
    ON account_business_connection_enrichment_jobs(next_attempt_at, id)
    WHERE status IN ('PENDING', 'RETRY_WAIT');

CREATE INDEX idx_account_business_connection_enrichment_jobs_stale_lease
    ON account_business_connection_enrichment_jobs(lease_until, id)
    WHERE status = 'PROCESSING';

-- 성공한 회사 등록 요청만 같은 transaction에 보존해 같은 멱등 키를 원 결과로 replay한다.
CREATE TABLE company_registration_requests (
    account_id BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    proposal_id UUID NOT NULL,
    proposal_revision INTEGER NOT NULL,
    document_id UUID NOT NULL,
    version_id UUID NOT NULL,
    business_number CHAR(10) NOT NULL,
    selected_primary_industry_id BIGINT NOT NULL,
    primary_industry_source VARCHAR(20) NOT NULL,
    company_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_company_registration_requests
        PRIMARY KEY (account_id, idempotency_key),
    CONSTRAINT uq_company_registration_requests_proposal
        UNIQUE (proposal_id),
    CONSTRAINT fk_company_registration_requests_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_proposal
        FOREIGN KEY (proposal_id, version_id)
        REFERENCES business_registration_verification_results(id, version_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_document_version
        FOREIGN KEY (version_id, document_id)
        REFERENCES company_document_versions(id, document_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_identity
        FOREIGN KEY (business_number) REFERENCES business_identities(business_number) ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_primary_industry
        FOREIGN KEY (selected_primary_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_company
        FOREIGN KEY (company_id, business_number)
        REFERENCES companies(id, business_number)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_registration_requests_membership
        FOREIGN KEY (membership_id, account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_company_registration_requests_digest
        CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_registration_requests_revision
        CHECK (proposal_revision >= 1),
    CONSTRAINT chk_company_registration_requests_primary_source
        CHECK (primary_industry_source IN ('NARA_ECHO', 'USER_SELECTED')),
    CONSTRAINT chk_company_registration_requests_lifecycle
        CHECK (completed_at = created_at)
);
