-- 기존 LEGACY·VERIFIED 회사의 필수값은 유지하고, 공개 조회로 만든 UNVERIFIED 회사만 일부 기본정보를 비울 수 있게 한다.
ALTER TABLE companies
    ALTER COLUMN representative_name DROP NOT NULL,
    DROP CONSTRAINT chk_companies_verification_status,
    DROP CONSTRAINT chk_companies_verification_lifecycle,
    ADD CONSTRAINT chk_companies_verification_status
        CHECK (verification_status IN ('LEGACY', 'UNVERIFIED', 'VERIFIED')),
    ADD CONSTRAINT chk_companies_verification_lifecycle
        CHECK (
            (
                verification_status = 'LEGACY'
                AND representative_name IS NOT NULL
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
                AND verification_evidence_purged_at IS NULL
            )
            OR
            (
                verification_status = 'UNVERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND btrim(company_name) <> ''
                AND opening_date IS NULL
                AND verified_at IS NULL
                AND verified_by_document_version_id IS NULL
                AND verification_evidence_purged_at IS NULL
            )
            OR
            (
                verification_status = 'VERIFIED'
                AND business_number ~ '^[0-9]{10}$'
                AND representative_name IS NOT NULL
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

-- 문서 인증 전에도 같은 사업자번호 identity가 생성된 회사를 가리킬 수 있게 별도 참조를 추가한다.
ALTER TABLE business_identities
    ADD COLUMN unverified_company_id BIGINT UNIQUE,
    ADD CONSTRAINT uq_business_identities_unverified_company_number
        UNIQUE (unverified_company_id, business_number),
    ADD CONSTRAINT fk_business_identities_unverified_company_number
        FOREIGN KEY (unverified_company_id, business_number)
        REFERENCES companies(id, business_number)
        ON DELETE RESTRICT,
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
                    AND unverified_company_id IS NULL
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

-- account와 key 범위의 완료 결과를 같은 등록 transaction에 저장한다.
CREATE TABLE unverified_company_registration_requests (
    account_id BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    connection_id UUID NOT NULL,
    business_number CHAR(10) NOT NULL,
    company_id BIGINT NOT NULL,
    membership_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_unverified_company_registration_requests
        PRIMARY KEY (account_id, idempotency_key),
    CONSTRAINT uq_unverified_company_registration_requests_connection
        UNIQUE (connection_id),
    CONSTRAINT fk_unverified_company_registration_requests_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_unverified_company_registration_requests_connection
        FOREIGN KEY (connection_id, account_id, business_number)
        REFERENCES account_business_connections(id, account_id, business_number)
        ON DELETE RESTRICT,
    CONSTRAINT fk_unverified_company_registration_requests_company
        FOREIGN KEY (company_id, business_number)
        REFERENCES companies(id, business_number)
        ON DELETE RESTRICT,
    CONSTRAINT fk_unverified_company_registration_requests_identity
        FOREIGN KEY (business_number)
        REFERENCES business_identities(business_number)
        ON DELETE RESTRICT,
    CONSTRAINT fk_unverified_company_registration_requests_membership
        FOREIGN KEY (membership_id, account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_unverified_company_registration_requests_digest
        CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_unverified_company_registration_requests_lifecycle
        CHECK (completed_at = created_at)
);
