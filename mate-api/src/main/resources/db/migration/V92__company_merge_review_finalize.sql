-- 합치기 요청과 검토 결과를 case에 붙이고 종료 상태를 명시한다.
ALTER TABLE company_merge_cases
    DROP CONSTRAINT chk_company_merge_cases_status,
    ADD COLUMN review_requested_by_account_id BIGINT,
    ADD COLUMN review_requested_by_membership_id BIGINT,
    ADD COLUMN review_request_message VARCHAR(1000),
    ADD COLUMN review_requested_at TIMESTAMPTZ,
    ADD COLUMN manual_settings_decision VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN rejected_by_account_id BIGINT,
    ADD COLUMN rejection_reason VARCHAR(500),
    ADD COLUMN rejected_at TIMESTAMPTZ,
    ADD COLUMN appeal_due_at TIMESTAMPTZ,
    ADD COLUMN finalized_by_account_id BIGINT,
    ADD COLUMN finalized_member_count INTEGER,
    ADD COLUMN finalized_at TIMESTAMPTZ,
    ADD CONSTRAINT uq_company_merge_cases_verified_pair UNIQUE (id, verified_company_id),
    ADD CONSTRAINT uq_company_merge_cases_company_pair UNIQUE (id, verified_company_id, source_company_id),
    ADD CONSTRAINT fk_company_merge_cases_review_request_account
        FOREIGN KEY (review_requested_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_company_merge_cases_review_request_membership
        FOREIGN KEY (review_requested_by_membership_id, review_requested_by_account_id, source_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_company_merge_cases_rejector
        FOREIGN KEY (rejected_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_company_merge_cases_finalizer
        FOREIGN KEY (finalized_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_company_merge_cases_status
        CHECK (status IN ('REVIEW_PENDING', 'REJECTED', 'FINALIZED')),
    ADD CONSTRAINT chk_company_merge_cases_request_message CHECK (
        review_request_message IS NULL
        OR (
            review_request_message = btrim(review_request_message)
            AND review_request_message <> ''
            AND char_length(review_request_message) <= 1000
            AND review_request_message !~ '[[:cntrl:]]'
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_request_shape CHECK (
        (
            review_requested_at IS NULL
            AND review_requested_by_account_id IS NULL
            AND review_requested_by_membership_id IS NULL
            AND review_request_message IS NULL
        )
        OR (
            review_requested_at IS NOT NULL
            AND review_requested_by_account_id IS NOT NULL
            AND review_requested_by_membership_id IS NOT NULL
            AND review_requested_at >= created_at
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_terminal_shape CHECK (
        (
            status = 'REVIEW_PENDING'
            AND rejected_by_account_id IS NULL
            AND rejection_reason IS NULL
            AND rejected_at IS NULL
            AND appeal_due_at IS NULL
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
        )
        OR (
            status = 'REJECTED'
            AND rejected_by_account_id IS NOT NULL
            AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL
            AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL
            AND appeal_due_at > rejected_at
            AND finalized_by_account_id IS NULL
            AND finalized_member_count IS NULL
            AND finalized_at IS NULL
        )
        OR (
            status = 'FINALIZED'
            AND rejected_by_account_id IS NULL
            AND rejection_reason IS NULL
            AND rejected_at IS NULL
            AND appeal_due_at IS NULL
            AND finalized_by_account_id IS NOT NULL
            AND finalized_member_count IS NOT NULL
            AND finalized_member_count >= 0
            AND finalized_at IS NOT NULL
            AND finalized_at >= created_at
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_rejection_reason CHECK (
        rejection_reason IS NULL
        OR (
            rejection_reason = btrim(rejection_reason)
            AND rejection_reason <> ''
            AND char_length(rejection_reason) <= 500
            AND rejection_reason !~ '[[:cntrl:]]'
        )
    );

-- 이의제기 대기 중에도 같은 회사에 새 합치기 case가 생기거나 회사 변경이 재개되지 않게 보호한다.
DROP INDEX uq_company_merge_cases_active_business_number;
CREATE UNIQUE INDEX uq_company_merge_cases_active_business_number
    ON company_merge_cases(business_number)
    WHERE status IN ('REVIEW_PENDING', 'REJECTED');

DROP INDEX uq_company_merge_cases_active_source_company;
CREATE UNIQUE INDEX uq_company_merge_cases_active_source_company
    ON company_merge_cases(source_company_id)
    WHERE status IN ('REVIEW_PENDING', 'REJECTED');

-- 같은 회사 안의 검토는 등록 자체가 요청이므로 별도 source 요청 없이 바로 검토한다.
UPDATE company_merge_cases
SET review_requested_by_account_id = initiated_by_account_id,
    review_requested_by_membership_id = initiator_membership_id,
    review_requested_at = created_at,
    manual_settings_decision = 'NOT_APPLICABLE'
WHERE type = 'IN_PLACE_MEMBER_REVIEW';

ALTER TABLE company_merge_cases
    ADD CONSTRAINT chk_company_merge_cases_manual_decision CHECK (
        manual_settings_decision IN ('PENDING', 'TRANSFER', 'SKIP', 'NOT_APPLICABLE')
        AND (
            (type = 'CROSS_COMPANY' AND manual_settings_decision <> 'NOT_APPLICABLE')
            OR (type = 'IN_PLACE_MEMBER_REVIEW' AND manual_settings_decision = 'NOT_APPLICABLE')
        )
    );

-- 기존 구성원마다 원본 소속을 고정하고, 일반 구성원은 source 직급명과 VIEWER 기본안으로 바로 승인할 수 있게 한다.
CREATE TABLE company_merge_member_decisions (
    case_id BIGINT NOT NULL,
    verified_company_id BIGINT NOT NULL,
    source_company_id BIGINT NOT NULL,
    source_membership_id BIGINT NOT NULL,
    source_account_id BIGINT NOT NULL,
    source_position_id BIGINT NOT NULL,
    source_position_type VARCHAR(20) NOT NULL,
    source_position_name VARCHAR(30) NOT NULL,
    decision VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    target_representative BOOLEAN,
    target_position_id BIGINT,
    target_position_name VARCHAR(30),
    permission_preset VARCHAR(20),
    version BIGINT NOT NULL DEFAULT 1,
    decided_by_account_id BIGINT,
    decided_at TIMESTAMPTZ,
    applied_membership_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (case_id, source_membership_id),
    CONSTRAINT uq_company_merge_member_decisions_case_account UNIQUE (case_id, source_account_id),
    CONSTRAINT uq_company_merge_member_decisions_applied_membership UNIQUE (applied_membership_id),
    CONSTRAINT fk_company_merge_member_decisions_case
        FOREIGN KEY (case_id, verified_company_id, source_company_id)
        REFERENCES company_merge_cases(id, verified_company_id, source_company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_member_decisions_source_membership
        FOREIGN KEY (source_membership_id, source_account_id, source_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_member_decisions_source_position
        FOREIGN KEY (source_position_id, source_company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_member_decisions_target_position
        FOREIGN KEY (target_position_id, verified_company_id)
        REFERENCES company_positions(id, company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_member_decisions_decider
        FOREIGN KEY (decided_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_member_decisions_applied_membership
        FOREIGN KEY (applied_membership_id, source_account_id, verified_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_merge_member_decisions_source_position_type
        CHECK (source_position_type IN ('CUSTOM', 'REPRESENTATIVE')),
    CONSTRAINT chk_company_merge_member_decisions_decision
        CHECK (decision IN ('PENDING', 'APPROVED', 'REJECTED')),
    CONSTRAINT chk_company_merge_member_decisions_preset
        CHECK (permission_preset IS NULL OR permission_preset IN ('VIEWER', 'AGENT', 'ADMIN')),
    CONSTRAINT chk_company_merge_member_decisions_version CHECK (version > 0),
    CONSTRAINT chk_company_merge_member_decisions_position_name CHECK (
        source_position_name = btrim(source_position_name)
        AND source_position_name <> ''
        AND char_length(source_position_name) <= 30
        AND source_position_name !~ '[[:cntrl:]]'
        AND (
            target_position_name IS NULL
            OR (
                target_position_name = btrim(target_position_name)
                AND target_position_name <> ''
                AND target_position_name <> '대표자'
                AND char_length(target_position_name) <= 30
                AND target_position_name !~ '[[:cntrl:]]'
            )
        )
    ),
    CONSTRAINT chk_company_merge_member_decisions_target_shape CHECK (
        (
            target_representative IS NULL
            AND target_position_id IS NULL
            AND target_position_name IS NULL
            AND permission_preset IS NULL
        )
        OR (
            target_representative = TRUE
            AND target_position_id IS NULL
            AND target_position_name IS NULL
            AND permission_preset = 'ADMIN'
        )
        OR (
            target_representative = FALSE
            AND (target_position_id IS NULL) <> (target_position_name IS NULL)
            AND permission_preset IS NOT NULL
        )
    ),
    CONSTRAINT chk_company_merge_member_decisions_lifecycle CHECK (
        updated_at >= created_at
        AND (
            (
                decision = 'PENDING'
                AND decided_by_account_id IS NULL
                AND decided_at IS NULL
                AND applied_membership_id IS NULL
            )
            OR (
                decision IN ('APPROVED', 'REJECTED')
                AND decided_by_account_id IS NOT NULL
                AND decided_at IS NOT NULL
                AND decided_at >= created_at
            )
        )
        AND (decision <> 'APPROVED' OR target_representative IS NOT NULL)
        AND (applied_membership_id IS NULL OR decision = 'APPROVED')
    )
);

CREATE INDEX idx_company_merge_member_decisions_review
    ON company_merge_member_decisions(case_id, decision, source_position_id, source_membership_id);

CREATE TABLE company_merge_member_decision_extra_permissions (
    case_id BIGINT NOT NULL,
    source_membership_id BIGINT NOT NULL,
    permission_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (case_id, source_membership_id, permission_code),
    CONSTRAINT fk_company_merge_member_decision_extra_permissions
        FOREIGN KEY (case_id, source_membership_id)
        REFERENCES company_merge_member_decisions(case_id, source_membership_id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_merge_member_decision_extra_permission_code CHECK (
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

-- 기존 대표자 한 명의 승인은 현재 case revision과 대표자 선택 지문에만 유효하다.
CREATE TABLE company_merge_representative_approvals (
    case_id BIGINT PRIMARY KEY,
    verified_company_id BIGINT NOT NULL,
    approver_account_id BIGINT NOT NULL,
    approver_membership_id BIGINT NOT NULL,
    approved_case_revision BIGINT NOT NULL,
    selection_fingerprint CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_merge_representative_approvals_case
        FOREIGN KEY (case_id, verified_company_id)
        REFERENCES company_merge_cases(id, verified_company_id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_merge_representative_approvals_membership
        FOREIGN KEY (approver_membership_id, approver_account_id, verified_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_merge_representative_approvals_revision CHECK (approved_case_revision > 0),
    CONSTRAINT chk_company_merge_representative_approvals_fingerprint
        CHECK (selection_fingerprint ~ '^[0-9a-f]{64}$')
);
