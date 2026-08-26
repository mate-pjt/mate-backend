-- Google이 실제 확인한 이메일은 사용자가 바꿀 수 있는 연락용 이메일과 분리해 마지막 확인값만 보존한다.
ALTER TABLE account_social_identities
    ADD COLUMN last_verified_email VARCHAR(254),
    ADD COLUMN last_verified_email_at TIMESTAMPTZ;

-- 기존 가입 거래가 남아 있는 identity만 그 당시 Google 확인값으로 보강한다.
-- accounts.email은 연락용 값이므로 확인 근거가 없는 identity에 복사하지 않는다.
WITH latest_verified_signup AS (
    SELECT DISTINCT ON (identity.id)
        identity.id AS identity_id,
        signup.verified_email,
        signup.issued_at
    FROM account_social_identities identity
    JOIN social_signup_transactions signup
      ON signup.provider = identity.provider
     AND signup.subject = identity.subject
     AND signup.status = 'CONSUMED'
    ORDER BY identity.id, signup.issued_at DESC, signup.id DESC
)
UPDATE account_social_identities identity
SET last_verified_email = lower(btrim(signup.verified_email)),
    last_verified_email_at = signup.issued_at
FROM latest_verified_signup signup
WHERE signup.identity_id = identity.id;

ALTER TABLE account_social_identities
    ADD CONSTRAINT chk_account_social_identities_verified_email
        CHECK (
            (last_verified_email IS NULL AND last_verified_email_at IS NULL)
            OR
            (
                last_verified_email IS NOT NULL
                AND last_verified_email_at IS NOT NULL
                AND last_verified_email = lower(btrim(last_verified_email))
                AND last_verified_email <> ''
                AND last_verified_email !~ '[[:cntrl:]]'
                -- signup ticket은 identity 생성 직전에 발급되므로 identity.created_at보다 이를 수 있다.
                AND last_verified_email_at <= updated_at
            )
        );

CREATE INDEX idx_account_social_identities_provider_verified_email
    ON account_social_identities(provider, last_verified_email)
    WHERE last_verified_email IS NOT NULL;

-- 사용자가 요청한 값과 회사가 실제 승인한 값을 분리해 신청 전체 lifecycle을 한 행에 보존한다.
CREATE TABLE company_membership_requests (
    id BIGSERIAL PRIMARY KEY,
    account_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    requested_representative BOOLEAN NOT NULL,
    requested_position_id BIGINT,
    proposed_position_name VARCHAR(30),
    message VARCHAR(500),
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    decided_by_account_id BIGINT,
    decision_at TIMESTAMPTZ,
    rejection_reason VARCHAR(300),
    applied_representative BOOLEAN,
    applied_position_id BIGINT,
    applied_membership_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    CONSTRAINT uq_company_membership_requests_identity UNIQUE (id, account_id, company_id),
    CONSTRAINT fk_company_membership_requests_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_requests_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_requests_requested_position
        FOREIGN KEY (requested_position_id, company_id)
        REFERENCES company_positions(id, company_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_requests_decider
        FOREIGN KEY (decided_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_requests_applied_position
        FOREIGN KEY (applied_position_id, company_id)
        REFERENCES company_positions(id, company_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_requests_applied_membership
        FOREIGN KEY (applied_membership_id, account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_requests_status
        CHECK (status IN ('PENDING', 'CANCELED', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_company_membership_requests_version CHECK (version > 0),
    CONSTRAINT chk_company_membership_requests_requested_position
        CHECK (
            (
                requested_representative
                AND requested_position_id IS NULL
                AND proposed_position_name IS NULL
            )
            OR
            (
                NOT requested_representative
                AND (requested_position_id IS NULL) <> (proposed_position_name IS NULL)
            )
        ),
    CONSTRAINT chk_company_membership_requests_proposed_position
        CHECK (
            proposed_position_name IS NULL
            OR (
                proposed_position_name = btrim(proposed_position_name)
                AND proposed_position_name <> ''
                AND proposed_position_name !~ '[[:cntrl:]]'
            )
        ),
    CONSTRAINT chk_company_membership_requests_message
        CHECK (
            message IS NULL
            OR (
                message = btrim(message)
                AND message <> ''
                AND char_length(message) <= 500
            )
        ),
    CONSTRAINT chk_company_membership_requests_rejection_reason
        CHECK (
            rejection_reason IS NULL
            OR (
                rejection_reason = btrim(rejection_reason)
                AND rejection_reason <> ''
                AND char_length(rejection_reason) <= 300
            )
        ),
    CONSTRAINT chk_company_membership_requests_lifecycle
        CHECK (
            (
                status = 'PENDING'
                AND decided_by_account_id IS NULL
                AND decision_at IS NULL
                AND rejection_reason IS NULL
                AND applied_representative IS NULL
                AND applied_position_id IS NULL
                AND applied_membership_id IS NULL
                AND completed_at IS NULL
            )
            OR
            (
                status = 'CANCELED'
                AND decided_by_account_id IS NULL
                AND decision_at IS NULL
                AND rejection_reason IS NULL
                AND applied_representative IS NULL
                AND applied_position_id IS NULL
                AND applied_membership_id IS NULL
                AND completed_at IS NOT NULL
            )
            OR
            (
                status = 'REJECTED'
                AND decided_by_account_id IS NOT NULL
                AND decision_at IS NOT NULL
                AND rejection_reason IS NOT NULL
                AND applied_representative IS NULL
                AND applied_position_id IS NULL
                AND applied_membership_id IS NULL
                AND completed_at = decision_at
            )
            OR
            (
                status = 'APPROVED'
                AND decided_by_account_id IS NOT NULL
                AND decision_at IS NOT NULL
                AND rejection_reason IS NULL
                AND applied_representative IS NOT NULL
                AND applied_position_id IS NOT NULL
                AND applied_membership_id IS NOT NULL
                AND completed_at = decision_at
            )
        ),
    CONSTRAINT chk_company_membership_requests_timestamps
        CHECK (
            updated_at >= created_at
            AND (completed_at IS NULL OR completed_at >= created_at)
            AND (decision_at IS NULL OR decision_at >= created_at)
        )
);

-- 한 계정이 여러 회사에 동시에 승인 대기하는 상태를 DB에서도 막는다.
CREATE UNIQUE INDEX uq_company_membership_requests_pending_account
    ON company_membership_requests(account_id)
    WHERE status = 'PENDING';

CREATE INDEX idx_company_membership_requests_account_latest
    ON company_membership_requests(account_id, created_at DESC, id DESC);

CREATE INDEX idx_company_membership_requests_company_pending
    ON company_membership_requests(company_id, created_at, id)
    WHERE status = 'PENDING';

-- 승인 순간의 leaf 권한을 이후 소속 변경과 독립된 감사 snapshot으로 남긴다.
CREATE TABLE company_membership_request_applied_permissions (
    request_id BIGINT NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_company_membership_request_applied_permissions PRIMARY KEY (request_id, permission_code),
    CONSTRAINT fk_company_membership_request_applied_permissions_request
        FOREIGN KEY (request_id) REFERENCES company_membership_requests(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_request_applied_permissions_code CHECK (
        permission_code IN (
            'COMPANY_INFORMATION_VIEW',
            'COMPANY_INFORMATION_EDIT',
            'COMPANY_INFORMATION_REFRESH_REQUEST',
            'COMPANY_INFORMATION_CHANGE_REVIEW',
            'COMPANY_VERIFICATION_DOCUMENT_MANAGE',
            'COMPANY_MEMBER_LIST_VIEW',
            'COMPANY_MEMBER_INVITE',
            'COMPANY_MEMBERSHIP_REQUEST_REVIEW',
            'COMPANY_MEMBER_PROFILE_EDIT',
            'COMPANY_MEMBER_PERMISSION_MANAGE',
            'COMPANY_MEMBER_REMOVE',
            'COMPANY_POSITION_MANAGE',
            'COMPANY_MERGE_REQUEST',
            'COMPANY_MERGE_REVIEW',
            'COMPANY_APPEAL_SUBMIT'
        )
    )
);
