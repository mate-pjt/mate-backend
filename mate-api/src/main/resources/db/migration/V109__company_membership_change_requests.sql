-- 대상 본인이 동의할 고정 제안과 발행 당시 자격을 보존한다. 시간 자동 만료는 두지 않는다.
CREATE TABLE company_membership_change_requests (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL REFERENCES companies(id) ON DELETE RESTRICT,
    target_membership_id BIGINT NOT NULL,
    target_account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    issuer_membership_id BIGINT NOT NULL,
    issuer_account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    kind VARCHAR(32) NOT NULL,
    expected_membership_version BIGINT NOT NULL,
    before_position_id BIGINT NOT NULL,
    before_position_version BIGINT NOT NULL,
    before_position_type VARCHAR(20) NOT NULL,
    before_position_name VARCHAR(30) NOT NULL,
    proposed_position_id BIGINT,
    proposed_position_version BIGINT,
    proposed_position_type VARCHAR(20),
    proposed_position_name VARCHAR(30),
    proposed_membership_status VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL,
    processed_at TIMESTAMPTZ,
    -- INVALIDATED일 때는 무효 상태를 확정한 명령 실행자이며, 대상의 승낙을 뜻하지 않는다.
    processed_by_account_id BIGINT REFERENCES accounts(id) ON DELETE RESTRICT,
    applied_membership_version BIGINT,
    invalidation_reason VARCHAR(48),
    CONSTRAINT uq_cmcr_id_company UNIQUE (id, company_id),
    CONSTRAINT uq_cmcr_id_kind UNIQUE (id, kind),
    CONSTRAINT fk_cmcr_target FOREIGN KEY (target_membership_id, target_account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_cmcr_issuer FOREIGN KEY (issuer_membership_id, issuer_account_id, company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_cmcr_before_position FOREIGN KEY (before_position_id, company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_cmcr_proposed_position FOREIGN KEY (proposed_position_id, company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT chk_cmcr_other_target CHECK (target_account_id <> issuer_account_id),
    CONSTRAINT chk_cmcr_kind CHECK (kind IN ('POSITION', 'PERMISSIONS', 'POSITION_AND_PERMISSIONS', 'REMOVE')),
    CONSTRAINT chk_cmcr_version CHECK (version > 0 AND expected_membership_version > 0 AND before_position_version > 0),
    CONSTRAINT chk_cmcr_before_position CHECK (
        before_position_type IN ('CUSTOM', 'REPRESENTATIVE') AND btrim(before_position_name) <> ''
        AND before_position_name = btrim(before_position_name) AND before_position_name !~ '[[:cntrl:]]'
    ),
    -- REMOVE에는 제안 직급이 없고, 나머지는 직급 snapshot 전체가 있어야 한다. NULL의 CHECK 우회를 차단한다.
    CONSTRAINT chk_cmcr_proposal CHECK (
        (kind = 'REMOVE' AND proposed_membership_status = 'REMOVED'
            AND proposed_position_id IS NULL AND proposed_position_version IS NULL
            AND proposed_position_type IS NULL AND proposed_position_name IS NULL)
        OR
        (kind <> 'REMOVE' AND proposed_membership_status = 'ACTIVE'
            AND proposed_position_id IS NOT NULL AND proposed_position_version IS NOT NULL AND proposed_position_version > 0
            AND proposed_position_type IS NOT NULL AND proposed_position_type IN ('CUSTOM', 'REPRESENTATIVE')
            AND proposed_position_name IS NOT NULL AND btrim(proposed_position_name) <> ''
            AND proposed_position_name = btrim(proposed_position_name) AND proposed_position_name !~ '[[:cntrl:]]')
    ),
    CONSTRAINT chk_cmcr_permissions_position CHECK (
        kind <> 'PERMISSIONS' OR
        (before_position_id = proposed_position_id AND before_position_version = proposed_position_version
            AND before_position_type = proposed_position_type AND before_position_name = proposed_position_name)
    ),
    CONSTRAINT chk_cmcr_status CHECK (status IN ('PENDING', 'APPLIED', 'REJECTED', 'CANCELED', 'INVALIDATED')),
    CONSTRAINT chk_cmcr_processed CHECK (
        (status = 'PENDING' AND processed_at IS NULL AND processed_by_account_id IS NULL)
        OR (status <> 'PENDING' AND processed_at IS NOT NULL AND processed_by_account_id IS NOT NULL AND processed_at >= created_at)
    ),
    CONSTRAINT chk_cmcr_applied CHECK (
        (status = 'APPLIED' AND applied_membership_version IS NOT NULL
            AND applied_membership_version = expected_membership_version + 1)
        OR (status <> 'APPLIED' AND applied_membership_version IS NULL)
    ),
    CONSTRAINT chk_cmcr_invalidation CHECK (
        (status = 'INVALIDATED' AND invalidation_reason IS NOT NULL AND invalidation_reason IN (
            'TARGET_CHANGED', 'TARGET_ENDED', 'TARGET_UNAVAILABLE', 'PROPOSED_POSITION_UNAVAILABLE',
            'PROPOSED_POSITION_CHANGED', 'PROPOSED_PERMISSIONS_INVALID'))
        OR (status <> 'INVALIDATED' AND invalidation_reason IS NULL)
    )
);

-- 무효 PENDING 확정은 회사 lock 아래 명령이 담당하며, 같은 대상의 대기 행 두 개를 저장할 수 없다.
CREATE UNIQUE INDEX uq_cmcr_pending_target ON company_membership_change_requests(target_membership_id) WHERE status = 'PENDING';
CREATE INDEX idx_cmcr_company_status_page ON company_membership_change_requests(company_id, status, created_at DESC, id DESC);
CREATE INDEX idx_cmcr_target_page ON company_membership_change_requests(target_account_id, created_at DESC, id DESC);

-- 집합의 완비·전후 동등성은 domain과 원자 저장이 보장한다. 여기서는 중복 leaf와 REMOVE의 제안 row를 차단한다.
CREATE TABLE company_membership_change_request_permissions (
    request_id BIGINT NOT NULL,
    request_kind VARCHAR(32) NOT NULL,
    snapshot_kind VARCHAR(16) NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    PRIMARY KEY (request_id, snapshot_kind, permission_code),
    CONSTRAINT fk_cmcr_permissions_request FOREIGN KEY (request_id, request_kind)
        REFERENCES company_membership_change_requests(id, kind) ON DELETE RESTRICT,
    CONSTRAINT chk_cmcr_snapshot_kind CHECK (snapshot_kind IN ('BEFORE', 'PROPOSED', 'ISSUER')),
    CONSTRAINT chk_cmcr_remove_permissions CHECK (request_kind <> 'REMOVE' OR snapshot_kind <> 'PROPOSED'),
    CONSTRAINT chk_cmcr_permission_code CHECK (permission_code IN (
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
    ))
);

-- 같은 회사·계정의 key를 모든 operation이 공유한다. NO_CHANGE는 행을 남기거나 key를 예약하지 않는다.
CREATE TABLE company_membership_change_request_commands (
    id BIGSERIAL PRIMARY KEY,
    company_id BIGINT NOT NULL REFERENCES companies(id) ON DELETE RESTRICT,
    actor_account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    operation VARCHAR(16) NOT NULL,
    request_key UUID NOT NULL,
    fingerprint VARCHAR(64) NOT NULL,
    request_id BIGINT NOT NULL,
    result_status VARCHAR(20) NOT NULL,
    result_request_version BIGINT NOT NULL,
    applied_membership_version BIGINT,
    processed_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_cmcr_command_key UNIQUE (company_id, actor_account_id, request_key),
    CONSTRAINT fk_cmcr_command_request FOREIGN KEY (request_id, company_id)
        REFERENCES company_membership_change_requests(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT chk_cmcr_operation CHECK (operation IN ('CREATE', 'ACCEPT', 'REJECT', 'CANCEL')),
    CONSTRAINT chk_cmcr_fingerprint CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_cmcr_command_version CHECK (result_request_version > 0),
    CONSTRAINT chk_cmcr_command_result CHECK (
        (operation = 'CREATE' AND result_status = 'PENDING')
        OR (operation = 'ACCEPT' AND result_status IN ('APPLIED', 'INVALIDATED'))
        OR (operation = 'REJECT' AND result_status IN ('REJECTED', 'INVALIDATED'))
        OR (operation = 'CANCEL' AND result_status IN ('CANCELED', 'INVALIDATED'))
    ),
    CONSTRAINT chk_cmcr_command_applied CHECK (
        (result_status = 'APPLIED' AND applied_membership_version IS NOT NULL AND applied_membership_version > 0)
        OR (result_status <> 'APPLIED' AND applied_membership_version IS NULL)
    )
);
CREATE INDEX idx_cmcr_command_request ON company_membership_change_request_commands(request_id);

-- 현재 schema의 기존 알림 종류를 보존하고 대상 본인에게 보낼 변경 요청 알림을 추가한다.
ALTER TABLE account_notifications DROP CONSTRAINT chk_account_notifications_type,
    ADD CONSTRAINT chk_account_notifications_type CHECK (type IN (
        'COMPANY_MEMBERSHIP_CHANGE_REQUEST_RECEIVED',
        'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
        'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
        'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
        'COMPANY_MEMBERSHIP_INVITATION_RECEIVED',
        'COMPANY_MERGE_REQUEST_RECEIVED',
        'COMPANY_MERGE_PROPOSAL_RECEIVED',
        'COMPANY_MERGE_REVIEW_OPENED',
        'COMPANY_MERGE_PROPOSAL_DECLINED',
        'COMPANY_MERGE_REJECTED',
        'COMPANY_MERGE_APPEAL_RECEIVED',
        'COMPANY_MERGE_INQUIRY_RECEIVED',
        'COMPANY_MERGE_CLEANUP_STARTED',
        'BID_NOTICE_CORRECTED',
        'BID_NOTICE_REANNOUNCED',
        'BID_NOTICE_RESULT_COMPLETED',
        'BID_NOTICE_DEADLINE_REMINDER'
    ));
