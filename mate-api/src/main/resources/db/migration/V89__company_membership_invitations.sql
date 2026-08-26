-- 회사 초대의 최신 의도와 종료 결과를 한 행에 보존한다. 원문 token은 저장하지 않는다.
CREATE TABLE company_membership_invitations (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL,
    invited_email VARCHAR(254) NOT NULL,
    invited_account_id BIGINT,
    invitee_display_name VARCHAR(100) NOT NULL,
    invited_by_account_id BIGINT NOT NULL,
    representative BOOLEAN NOT NULL,
    requested_position_id BIGINT,
    proposed_position_name VARCHAR(30),
    message VARCHAR(500),
    status VARCHAR(20) NOT NULL,
    version BIGINT NOT NULL DEFAULT 1,
    token_digest CHAR(64),
    delivery_version BIGINT NOT NULL DEFAULT 1,
    expires_at TIMESTAMPTZ NOT NULL,
    applied_position_id BIGINT,
    applied_membership_id BIGINT,
    canceled_by_account_id BIGINT,
    canceled_at TIMESTAMPTZ,
    declined_by_account_id BIGINT,
    declined_at TIMESTAMPTZ,
    accepted_by_account_id BIGINT,
    accepted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    CONSTRAINT uq_company_membership_invitations_id_company UNIQUE (id, company_id),
    CONSTRAINT fk_company_membership_invitations_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_invited_account
        FOREIGN KEY (invited_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_inviter
        FOREIGN KEY (invited_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_requested_position
        FOREIGN KEY (requested_position_id, company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_applied_position
        FOREIGN KEY (applied_position_id, company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_applied_membership
        FOREIGN KEY (applied_membership_id, accepted_by_account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_canceler
        FOREIGN KEY (canceled_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_decliner
        FOREIGN KEY (declined_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_membership_invitations_acceptor
        FOREIGN KEY (accepted_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_membership_invitations_token_digest UNIQUE (token_digest),
    CONSTRAINT chk_company_membership_invitations_email CHECK (
        invited_email = lower(btrim(invited_email))
        AND invited_email <> ''
        AND invited_email !~ '[[:cntrl:]]'
    ),
    CONSTRAINT chk_company_membership_invitations_name CHECK (
        invitee_display_name = btrim(invitee_display_name)
        AND invitee_display_name <> ''
        AND char_length(invitee_display_name) <= 100
        AND invitee_display_name !~ '[[:cntrl:]]'
    ),
    CONSTRAINT chk_company_membership_invitations_status
        CHECK (status IN ('PENDING', 'CANCELED', 'EXPIRED', 'DECLINED', 'ACCEPTED')),
    CONSTRAINT chk_company_membership_invitations_version CHECK (version > 0 AND delivery_version > 0),
    CONSTRAINT chk_company_membership_invitations_token CHECK (
        token_digest IS NULL OR token_digest ~ '^[0-9a-f]{64}$'
    ),
    CONSTRAINT chk_company_membership_invitations_position CHECK (
        (
            representative
            AND requested_position_id IS NULL
            AND proposed_position_name IS NULL
        ) OR (
            NOT representative
            AND (requested_position_id IS NULL) <> (proposed_position_name IS NULL)
        )
    ),
    CONSTRAINT chk_company_membership_invitations_proposed_position CHECK (
        proposed_position_name IS NULL OR (
            proposed_position_name = btrim(proposed_position_name)
            AND proposed_position_name <> ''
            AND char_length(proposed_position_name) <= 30
            AND proposed_position_name !~ '[[:cntrl:]]'
        )
    ),
    CONSTRAINT chk_company_membership_invitations_message CHECK (
        message IS NULL OR (
            message = btrim(message)
            AND message <> ''
            AND char_length(message) <= 500
            AND message !~ '[[:cntrl:]]'
        )
    ),
    CONSTRAINT chk_company_membership_invitations_lifecycle CHECK (
        (
            status = 'PENDING'
            AND token_digest IS NOT NULL
            AND applied_position_id IS NULL
            AND applied_membership_id IS NULL
            AND canceled_by_account_id IS NULL
            AND canceled_at IS NULL
            AND declined_by_account_id IS NULL
            AND declined_at IS NULL
            AND accepted_by_account_id IS NULL
            AND accepted_at IS NULL
            AND completed_at IS NULL
        ) OR (
            status = 'CANCELED'
            AND token_digest IS NULL
            AND applied_position_id IS NULL
            AND applied_membership_id IS NULL
            AND canceled_at IS NOT NULL
            AND declined_by_account_id IS NULL
            AND declined_at IS NULL
            AND accepted_by_account_id IS NULL
            AND accepted_at IS NULL
            AND completed_at = canceled_at
        ) OR (
            status = 'EXPIRED'
            AND token_digest IS NULL
            AND applied_position_id IS NULL
            AND applied_membership_id IS NULL
            AND canceled_by_account_id IS NULL
            AND canceled_at IS NULL
            AND declined_by_account_id IS NULL
            AND declined_at IS NULL
            AND accepted_by_account_id IS NULL
            AND accepted_at IS NULL
            AND completed_at IS NOT NULL
        ) OR (
            status = 'DECLINED'
            AND token_digest IS NULL
            AND applied_position_id IS NULL
            AND applied_membership_id IS NULL
            AND canceled_by_account_id IS NULL
            AND canceled_at IS NULL
            AND declined_by_account_id IS NOT NULL
            AND declined_at IS NOT NULL
            AND accepted_by_account_id IS NULL
            AND accepted_at IS NULL
            AND completed_at = declined_at
        ) OR (
            status = 'ACCEPTED'
            AND token_digest IS NULL
            AND applied_position_id IS NOT NULL
            AND applied_membership_id IS NOT NULL
            AND canceled_by_account_id IS NULL
            AND canceled_at IS NULL
            AND declined_by_account_id IS NULL
            AND declined_at IS NULL
            AND accepted_by_account_id IS NOT NULL
            AND accepted_at IS NOT NULL
            AND completed_at = accepted_at
        )
    ),
    CONSTRAINT chk_company_membership_invitations_timestamps CHECK (
        updated_at >= created_at
        AND expires_at > created_at
        AND (completed_at IS NULL OR completed_at >= created_at)
    )
);

CREATE UNIQUE INDEX uq_company_membership_invitations_pending_company_email
    ON company_membership_invitations(company_id, invited_email)
    WHERE status = 'PENDING';

CREATE INDEX idx_company_membership_invitations_company_latest
    ON company_membership_invitations(company_id, created_at DESC, id DESC);

CREATE INDEX idx_company_membership_invitations_invited_account_pending
    ON company_membership_invitations(invited_account_id, id)
    WHERE status = 'PENDING' AND invited_account_id IS NOT NULL;

CREATE TABLE company_membership_invitation_permissions (
    invitation_id BIGINT NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_company_membership_invitation_permissions PRIMARY KEY (invitation_id, permission_code),
    CONSTRAINT fk_company_membership_invitation_permissions_invitation
        FOREIGN KEY (invitation_id) REFERENCES company_membership_invitations(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_invitation_permissions_code CHECK (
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

-- SMTP 결과는 token과 메일 본문 없이 delivery version별 한 번의 시도만 기록한다.
CREATE TABLE company_membership_invitation_mail_deliveries (
    invitation_id BIGINT NOT NULL,
    delivery_version BIGINT NOT NULL,
    status VARCHAR(20) NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    claimed_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    CONSTRAINT pk_company_membership_invitation_mail_deliveries
        PRIMARY KEY (invitation_id, delivery_version),
    CONSTRAINT fk_company_membership_invitation_mail_deliveries_invitation
        FOREIGN KEY (invitation_id) REFERENCES company_membership_invitations(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_invitation_mail_deliveries_status
        CHECK (status IN ('PENDING', 'SENDING', 'SENT', 'FAILED', 'SUPERSEDED')),
    CONSTRAINT chk_company_membership_invitation_mail_deliveries_lifecycle CHECK (
        (status IN ('PENDING', 'SUPERSEDED') AND claimed_at IS NULL AND sent_at IS NULL AND failed_at IS NULL)
        OR (status = 'SENDING' AND claimed_at IS NOT NULL AND sent_at IS NULL AND failed_at IS NULL)
        OR (status = 'SENT' AND claimed_at IS NOT NULL AND sent_at IS NOT NULL AND failed_at IS NULL)
        OR (status = 'FAILED' AND claimed_at IS NOT NULL AND sent_at IS NULL AND failed_at IS NOT NULL)
    )
);

-- 로그인 왕복 동안만 초대 delivery version을 연결하며 handoff 원문도 digest만 저장한다.
CREATE TABLE company_membership_invitation_handoffs (
    id BIGSERIAL PRIMARY KEY,
    handoff_digest CHAR(64) NOT NULL,
    invitation_id BIGINT NOT NULL,
    invitation_delivery_version BIGINT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_company_membership_invitation_handoffs_digest UNIQUE (handoff_digest),
    CONSTRAINT fk_company_membership_invitation_handoffs_invitation
        FOREIGN KEY (invitation_id) REFERENCES company_membership_invitations(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_membership_invitation_handoffs_digest
        CHECK (handoff_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_membership_invitation_handoffs_version
        CHECK (invitation_delivery_version > 0),
    CONSTRAINT chk_company_membership_invitation_handoffs_lifecycle CHECK (
        expires_at > created_at
        AND (consumed_at IS NULL OR consumed_at >= created_at)
    )
);

CREATE INDEX idx_company_membership_invitation_handoffs_invitation
    ON company_membership_invitation_handoffs(invitation_id, created_at DESC);
