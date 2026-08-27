-- 운영 판정 actor operator는 account가 아니라 platform operator 감사 주체다.
ALTER TABLE company_registration_dispute_decisions
    ADD CONSTRAINT fk_company_registration_dispute_decisions_operator
        FOREIGN KEY (actor_operator_id) REFERENCES platform_operators(id) ON DELETE RESTRICT,
    DROP CONSTRAINT chk_company_registration_dispute_decisions_revision,
    ADD CONSTRAINT chk_company_registration_dispute_decisions_revision
        CHECK (expected_revision > 0 AND result_revision = expected_revision + 1);

-- appeal 사실을 지우지 않고 재검토·cleanup·인증 취소 terminal로 전이할 수 있게 한다.
ALTER TABLE company_merge_cases
    DROP CONSTRAINT chk_company_merge_cases_status,
    DROP CONSTRAINT chk_company_merge_cases_terminal_shape,
    ADD CONSTRAINT chk_company_merge_cases_status CHECK (
        status IN (
            'REVIEW_PENDING', 'REJECTED', 'APPEAL_SUBMITTED', 'FINALIZED',
            'CLEANUP_PENDING', 'CLEANUP_COMPLETED', 'VERIFICATION_CANCELLED'
        )
    ),
    ADD CONSTRAINT chk_company_merge_cases_terminal_shape CHECK (
        (
            status = 'REVIEW_PENDING'
            AND finalized_by_account_id IS NULL AND finalized_member_count IS NULL AND finalized_at IS NULL
            AND cleanup_started_at IS NULL AND cleanup_completed_at IS NULL
            AND (
                (
                    rejected_by_account_id IS NULL AND rejection_reason IS NULL AND rejected_at IS NULL
                    AND appeal_due_at IS NULL AND appeal_submitted_by_account_id IS NULL AND appeal_submitted_at IS NULL
                )
                OR (
                    rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
                    AND rejected_at IS NOT NULL AND rejected_at >= created_at
                    AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
                    AND appeal_submitted_by_account_id IS NOT NULL AND appeal_submitted_at IS NOT NULL
                    AND appeal_submitted_at >= rejected_at AND appeal_submitted_at < appeal_due_at
                )
            )
        )
        OR (
            status = 'REJECTED'
            AND rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
            AND appeal_submitted_by_account_id IS NULL AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NULL AND finalized_member_count IS NULL AND finalized_at IS NULL
            AND cleanup_started_at IS NULL AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'APPEAL_SUBMITTED'
            AND rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
            AND appeal_submitted_by_account_id IS NOT NULL AND appeal_submitted_at IS NOT NULL
            AND appeal_submitted_at >= rejected_at AND appeal_submitted_at < appeal_due_at
            AND finalized_by_account_id IS NULL AND finalized_member_count IS NULL AND finalized_at IS NULL
            AND cleanup_started_at IS NULL AND cleanup_completed_at IS NULL
        )
        OR (
            status = 'FINALIZED'
            AND rejected_by_account_id IS NULL AND rejection_reason IS NULL AND rejected_at IS NULL
            AND appeal_due_at IS NULL AND appeal_submitted_by_account_id IS NULL AND appeal_submitted_at IS NULL
            AND finalized_by_account_id IS NOT NULL AND finalized_member_count IS NOT NULL AND finalized_member_count >= 0
            AND finalized_at IS NOT NULL AND finalized_at >= created_at
            AND cleanup_started_at IS NULL AND cleanup_completed_at IS NULL
        )
        OR (
            status IN ('CLEANUP_PENDING', 'CLEANUP_COMPLETED')
            AND finalized_by_account_id IS NULL AND finalized_member_count IS NULL AND finalized_at IS NULL
            AND cleanup_started_at IS NOT NULL AND cleanup_started_at >= created_at
            AND (
                (status = 'CLEANUP_PENDING' AND cleanup_completed_at IS NULL)
                OR (status = 'CLEANUP_COMPLETED' AND cleanup_completed_at IS NOT NULL AND cleanup_completed_at >= cleanup_started_at)
            )
            AND (
                (
                    rejected_by_account_id IS NULL AND rejection_reason IS NULL AND rejected_at IS NULL
                    AND appeal_due_at IS NULL AND appeal_submitted_by_account_id IS NULL AND appeal_submitted_at IS NULL
                )
                OR (
                    rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
                    AND rejected_at IS NOT NULL AND rejected_at >= created_at
                    AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
                    AND appeal_submitted_by_account_id IS NULL AND appeal_submitted_at IS NULL
                    AND cleanup_started_at >= appeal_due_at
                )
                OR (
                    rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
                    AND rejected_at IS NOT NULL AND rejected_at >= created_at
                    AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
                    AND appeal_submitted_by_account_id IS NOT NULL AND appeal_submitted_at IS NOT NULL
                    AND appeal_submitted_at >= rejected_at AND appeal_submitted_at < appeal_due_at
                    AND cleanup_started_at >= appeal_submitted_at
                )
            )
        )
        OR (
            status = 'VERIFICATION_CANCELLED'
            AND rejected_by_account_id IS NOT NULL AND rejection_reason IS NOT NULL
            AND rejected_at IS NOT NULL AND rejected_at >= created_at
            AND appeal_due_at IS NOT NULL AND appeal_due_at > rejected_at
            AND appeal_submitted_by_account_id IS NOT NULL AND appeal_submitted_at IS NOT NULL
            AND appeal_submitted_at >= rejected_at AND appeal_submitted_at < appeal_due_at
            AND finalized_by_account_id IS NULL AND finalized_member_count IS NULL AND finalized_at IS NULL
            AND cleanup_started_at IS NULL AND cleanup_completed_at IS NULL
        )
    );
