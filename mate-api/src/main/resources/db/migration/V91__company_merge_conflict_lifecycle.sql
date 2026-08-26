-- 같은 사업자번호의 활성 인증 회사와 활성 미인증 회사가 충돌 처리 동안 한 건씩 공존할 수 있게 한다.
ALTER TABLE companies
    DROP CONSTRAINT companies_business_number_key;

CREATE UNIQUE INDEX uq_companies_active_verified_business_number
    ON companies(business_number)
    WHERE deleted_at IS NULL AND verification_status IN ('LEGACY', 'VERIFIED');

CREATE UNIQUE INDEX uq_companies_active_unverified_business_number
    ON companies(business_number)
    WHERE deleted_at IS NULL AND verification_status = 'UNVERIFIED';

-- 인증 회사가 새로 생겨도 보호 중인 미인증 회사 참조를 유지하도록 identity 수명주기를 확장한다.
ALTER TABLE business_identities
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

-- 회사 간 합치기와 같은 회사 안의 기존 구성원 검토를 하나의 수명주기로 추적한다.
CREATE TABLE company_merge_cases (
    id BIGSERIAL PRIMARY KEY,
    business_number CHAR(10) NOT NULL,
    type VARCHAR(40) NOT NULL,
    status VARCHAR(30) NOT NULL,
    verified_company_id BIGINT NOT NULL,
    source_company_id BIGINT NOT NULL,
    initiated_by_account_id BIGINT NOT NULL,
    initiator_membership_id BIGINT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    decision_due_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_merge_cases_registration_result
        UNIQUE (id, verified_company_id, business_number),
    CONSTRAINT fk_company_merge_cases_identity
        FOREIGN KEY (business_number) REFERENCES business_identities(business_number) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_cases_verified_company
        FOREIGN KEY (verified_company_id, business_number)
        REFERENCES companies(id, business_number) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_cases_source_company
        FOREIGN KEY (source_company_id, business_number)
        REFERENCES companies(id, business_number) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_cases_initiator
        FOREIGN KEY (initiated_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_cases_initiator_membership
        FOREIGN KEY (initiator_membership_id, initiated_by_account_id, verified_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_merge_cases_type
        CHECK (type IN ('CROSS_COMPANY', 'IN_PLACE_MEMBER_REVIEW')),
    CONSTRAINT chk_company_merge_cases_status
        CHECK (status = 'REVIEW_PENDING'),
    CONSTRAINT chk_company_merge_cases_revision CHECK (revision > 0),
    CONSTRAINT chk_company_merge_cases_shape CHECK (
        (
            type = 'CROSS_COMPANY'
            AND verified_company_id <> source_company_id
            AND decision_due_at IS NOT NULL
            AND decision_due_at > created_at
        )
        OR
        (
            type = 'IN_PLACE_MEMBER_REVIEW'
            AND verified_company_id = source_company_id
            AND decision_due_at IS NULL
        )
    ),
    CONSTRAINT chk_company_merge_cases_timestamps CHECK (updated_at >= created_at)
);

CREATE UNIQUE INDEX uq_company_merge_cases_active_business_number
    ON company_merge_cases(business_number)
    WHERE status = 'REVIEW_PENDING';

CREATE UNIQUE INDEX uq_company_merge_cases_active_source_company
    ON company_merge_cases(source_company_id)
    WHERE status = 'REVIEW_PENDING';

CREATE INDEX idx_company_merge_cases_verified_company
    ON company_merge_cases(verified_company_id, created_at DESC, id DESC);

-- 등록 replay도 최초 선택과 충돌 수명주기 결과를 그대로 반환한다.
ALTER TABLE company_registration_requests
    ADD COLUMN conflict_choice VARCHAR(40),
    ADD COLUMN conflict_case_id BIGINT,
    ADD CONSTRAINT chk_company_registration_requests_conflict_choice
        CHECK (
            conflict_choice IS NULL
            OR conflict_choice IN ('REUSE_EXISTING', 'CREATE_NEW_VERIFIED')
        ),
    ADD CONSTRAINT fk_company_registration_requests_conflict_case
        FOREIGN KEY (conflict_case_id, company_id, business_number)
        REFERENCES company_merge_cases(id, verified_company_id, business_number)
        ON DELETE RESTRICT;
