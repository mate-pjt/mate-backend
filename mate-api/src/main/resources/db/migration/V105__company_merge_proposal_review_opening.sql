-- 최초 제안, source의 실제 응답, 검토 개시를 분리한다. 기존 writer는 새 필드를 모두 null로 저장할 수 있다.
ALTER TABLE company_merge_cases
    ADD COLUMN proposed_by_account_id BIGINT,
    ADD COLUMN proposed_by_membership_id BIGINT,
    ADD COLUMN proposal_message VARCHAR(1000),
    ADD COLUMN proposed_at TIMESTAMPTZ,
    ADD COLUMN proposal_response_due_at TIMESTAMPTZ,
    ADD COLUMN proposal_response_decision VARCHAR(20),
    ADD COLUMN proposal_responded_by_account_id BIGINT,
    ADD COLUMN proposal_responded_by_membership_id BIGINT,
    ADD COLUMN proposal_responded_at TIMESTAMPTZ,
    ADD COLUMN proposal_decline_reason VARCHAR(500),
    ADD COLUMN review_opened_at TIMESTAMPTZ,
    ADD COLUMN review_open_origin VARCHAR(40),
    ADD COLUMN rejection_origin VARCHAR(40),
    -- 소속 ID·계정·회사 묶음이 맞는지 보장한다. 현재 ACTIVE 상태와 leaf 권한은 저장 transaction에서 검사한다.
    ADD CONSTRAINT fk_company_merge_cases_proposer_membership
        FOREIGN KEY (proposed_by_membership_id, proposed_by_account_id, verified_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    ADD CONSTRAINT fk_company_merge_cases_responder_membership
        FOREIGN KEY (proposal_responded_by_membership_id, proposal_responded_by_account_id, source_company_id)
        REFERENCES company_memberships(id, account_id, company_id) ON DELETE RESTRICT,
    -- 제안 기간 계산은 domain 정책이 소유하고 DB는 저장된 시각의 순서와 null 묶음만 검사한다.
    ADD CONSTRAINT chk_company_merge_cases_proposal_shape CHECK (
        (
            proposed_at IS NULL AND proposed_by_account_id IS NULL AND proposed_by_membership_id IS NULL
            AND proposal_response_due_at IS NULL AND proposal_message IS NULL
        )
        OR (
            type = 'CROSS_COMPANY'
            AND proposed_at IS NOT NULL AND proposed_by_account_id IS NOT NULL AND proposed_by_membership_id IS NOT NULL
            AND proposal_response_due_at IS NOT NULL
            AND proposed_at >= created_at AND proposal_response_due_at > proposed_at
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_proposal_message CHECK (
        proposal_message IS NULL
        OR (
            proposal_message = btrim(proposal_message) AND proposal_message <> ''
            AND char_length(proposal_message) <= 1000 AND proposal_message !~ '[[:cntrl:]]'
        )
    ),
    -- 응답은 과거 사실로 보존한다. 이후 이의제기·재검토·최종화의 현재 status나 rejection 필드에 묶지 않는다.
    ADD CONSTRAINT chk_company_merge_cases_proposal_response_shape CHECK (
        (
            proposal_response_decision IS NULL AND proposal_responded_by_account_id IS NULL
            AND proposal_responded_by_membership_id IS NULL AND proposal_responded_at IS NULL
            AND proposal_decline_reason IS NULL
        )
        OR (
            proposed_at IS NOT NULL AND proposal_response_due_at IS NOT NULL
            AND proposal_response_decision IS NOT NULL AND proposal_response_decision IN ('ACCEPT', 'DECLINE')
            AND proposal_responded_by_account_id IS NOT NULL AND proposal_responded_by_membership_id IS NOT NULL
            AND proposal_responded_at IS NOT NULL
            AND proposal_responded_at >= proposed_at AND proposal_responded_at < proposal_response_due_at
            AND (
                (proposal_response_decision = 'ACCEPT' AND proposal_decline_reason IS NULL)
                OR (proposal_response_decision = 'DECLINE' AND proposal_decline_reason IS NOT NULL)
            )
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_proposal_decline_reason CHECK (
        proposal_decline_reason IS NULL
        OR (
            proposal_decline_reason = btrim(proposal_decline_reason) AND proposal_decline_reason <> ''
            AND char_length(proposal_decline_reason) <= 500 AND proposal_decline_reason !~ '[[:cntrl:]]'
        )
    ),
    -- 구버전 writer가 실제 신청만 저장할 수 있으므로 기존 request-shape는 유지하고 새 개시 묶음만 검사한다.
    ADD CONSTRAINT chk_company_merge_cases_review_opening_shape CHECK (
        (review_opened_at IS NULL AND review_open_origin IS NULL)
        OR (
            review_opened_at IS NOT NULL AND review_open_origin IS NOT NULL
            AND review_opened_at >= created_at
            AND (
                (
                    review_open_origin = 'SOURCE_REQUEST' AND type = 'CROSS_COMPANY'
                    AND review_requested_at IS NOT NULL AND review_opened_at = review_requested_at
                )
                OR (
                    review_open_origin = 'SOURCE_ACCEPTED' AND type = 'CROSS_COMPANY'
                    AND proposal_response_decision IS NOT NULL AND proposal_response_decision = 'ACCEPT'
                    AND proposal_responded_at IS NOT NULL AND review_opened_at = proposal_responded_at
                )
                OR (
                    review_open_origin = 'TARGET_PROPOSAL_TIMEOUT' AND type = 'CROSS_COMPANY'
                    AND proposed_at IS NOT NULL AND proposal_response_due_at IS NOT NULL
                    AND proposal_response_decision IS NULL AND review_requested_at IS NULL
                    AND review_opened_at >= proposal_response_due_at
                )
                OR (
                    review_open_origin = 'IN_PLACE_REGISTRATION' AND type = 'IN_PLACE_MEMBER_REVIEW'
                    AND review_requested_at IS NOT NULL AND review_opened_at = review_requested_at
                )
                -- 운영 판정의 근거는 append-only dispute decision에 보존하며 저장 writer가 같은 transaction에서 연결한다.
                OR (review_open_origin = 'ADMIN_REVIEW_REQUIRED' AND type = 'CROSS_COMPANY')
            )
        )
    ),
    -- 과거 writer가 이 필드를 알지 못해도 기존 거절·최종화가 가능하도록 null을 허용한다.
    ADD CONSTRAINT chk_company_merge_cases_rejection_origin CHECK (
        rejection_origin IS NULL OR rejection_origin IN ('SOURCE_PROPOSAL_DECLINED', 'TARGET_REVIEW_REJECTED')
    );

-- 저장된 실제 신청·기존 동일 회사 등록의 개시만 복사한다. 신청자나 동의 시각을 새로 만들지 않는다.
UPDATE company_merge_cases
SET review_opened_at = review_requested_at,
    review_open_origin = CASE
        WHEN type = 'CROSS_COMPANY' THEN 'SOURCE_REQUEST'
        WHEN type = 'IN_PLACE_MEMBER_REVIEW' THEN 'IN_PLACE_REGISTRATION'
    END
WHERE review_requested_at IS NOT NULL;

-- 별도 제안의 응답 기한으로 미응답 자동 개시 후보를 찾는다. 실제 신청은 legacy writer 호환을 위해 제외한다.
CREATE INDEX idx_company_merge_cases_proposal_response_due
    ON company_merge_cases(proposal_response_due_at, id)
    WHERE type = 'CROSS_COMPANY' AND status = 'REVIEW_PENDING'
      AND proposed_at IS NOT NULL AND proposal_response_decision IS NULL
      AND review_opened_at IS NULL AND review_requested_at IS NULL;
