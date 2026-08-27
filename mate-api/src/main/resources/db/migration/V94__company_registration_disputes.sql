-- 운영 판정은 case 상태와 분리된 append-only 감사 근거로 보존한다.
CREATE TABLE company_registration_dispute_decisions (
    id BIGSERIAL PRIMARY KEY,
    case_id BIGINT NOT NULL,
    review_reason VARCHAR(50) NOT NULL,
    decision VARCHAR(60) NOT NULL,
    expected_revision BIGINT NOT NULL,
    result_revision BIGINT NOT NULL,
    idempotency_key UUID NOT NULL,
    request_digest CHAR(64) NOT NULL,
    actor_principal VARCHAR(200) NOT NULL,
    actor_operator_id BIGINT,
    decision_reason VARCHAR(1000) NOT NULL,
    user_response VARCHAR(1000) NOT NULL,
    decided_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_company_registration_dispute_decisions_case
        FOREIGN KEY (case_id) REFERENCES company_merge_cases(id) ON DELETE RESTRICT,
    CONSTRAINT uq_company_registration_dispute_decisions_actor_request
        UNIQUE (actor_principal, idempotency_key),
    CONSTRAINT uq_company_registration_dispute_decisions_case_revision
        UNIQUE (case_id, result_revision),
    CONSTRAINT chk_company_registration_dispute_decisions_review_reason
        CHECK (review_reason IN ('APPEAL_SUBMITTED', 'VERIFIED_COMPANY_RESPONSE_OVERDUE')),
    CONSTRAINT chk_company_registration_dispute_decisions_decision
        CHECK (decision IN (
            'KEEP_VERIFIED_COMPANY',
            'REQUIRE_COMPANY_REVIEW',
            'CANCEL_VERIFICATION_AND_RESTORE_SOURCE'
        )),
    CONSTRAINT chk_company_registration_dispute_decisions_revision
        CHECK (expected_revision > 0 AND result_revision > expected_revision),
    CONSTRAINT chk_company_registration_dispute_decisions_digest
        CHECK (request_digest ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_company_registration_dispute_decisions_actor
        CHECK (
            actor_principal = btrim(actor_principal)
            AND actor_principal <> ''
            AND char_length(actor_principal) <= 200
            AND actor_principal !~ '[[:cntrl:]]'
            AND (actor_operator_id IS NULL OR actor_operator_id > 0)
        ),
    CONSTRAINT chk_company_registration_dispute_decisions_text
        CHECK (
            decision_reason = btrim(decision_reason)
            AND decision_reason <> ''
            AND char_length(decision_reason) <= 1000
            AND decision_reason !~ '[[:cntrl:]]'
            AND user_response = btrim(user_response)
            AND user_response <> ''
            AND char_length(user_response) <= 1000
            AND user_response !~ '[[:cntrl:]]'
        )
);

CREATE INDEX idx_company_registration_dispute_decisions_case_history
    ON company_registration_dispute_decisions(case_id, decided_at DESC, id DESC);

CREATE INDEX idx_company_registration_dispute_decisions_completed
    ON company_registration_dispute_decisions(decided_at DESC, case_id, id DESC)
    WHERE decision IN ('KEEP_VERIFIED_COMPANY', 'CANCEL_VERIFICATION_AND_RESTORE_SOURCE');

-- 현재 운영 대기열의 두 분기는 서로 다른 경계 시각으로 오래된 사건부터 찾는다.
CREATE INDEX idx_company_merge_cases_admin_appeal_queue
    ON company_merge_cases(appeal_submitted_at, id)
    WHERE type = 'CROSS_COMPANY' AND status = 'APPEAL_SUBMITTED';

CREATE INDEX idx_company_merge_cases_admin_response_overdue_queue
    ON company_merge_cases(decision_due_at, id)
    WHERE type = 'CROSS_COMPANY'
      AND status = 'REVIEW_PENDING'
      AND review_requested_at IS NOT NULL;
