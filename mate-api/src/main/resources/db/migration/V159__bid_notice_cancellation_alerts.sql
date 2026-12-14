-- 기존 행의 허용 범위를 유지하면서 새로 들어오는 공고 취소 사건도 검사한다.
-- 제약 교체 시 전체 표를 읽지 않도록 기존 행 검증은 다음 마이그레이션에서 실행한다.
ALTER TABLE bid_notice_alert_events
    DROP CONSTRAINT chk_bn_alert_event_type,
    DROP CONSTRAINT chk_bn_alert_event_references,
    ADD CONSTRAINT chk_bn_alert_event_type
        CHECK (event_type IN ('CORRECTED', 'CANCELLED', 'REANNOUNCED', 'RESULT_COMPLETED')) NOT VALID,
    ADD CONSTRAINT chk_bn_alert_event_references CHECK (
        (
            event_type IN ('CORRECTED', 'CANCELLED')
            AND followed_bid_notice_id = target_bid_notice_id
            AND bid_notice_result_id IS NULL
        )
        OR (
            event_type = 'REANNOUNCED'
            AND followed_bid_notice_id <> target_bid_notice_id
            AND bid_notice_result_id IS NULL
        )
        OR (
            event_type = 'RESULT_COMPLETED'
            AND followed_bid_notice_id = target_bid_notice_id
            AND bid_notice_result_id IS NOT NULL
        )
    ) NOT VALID;

ALTER TABLE account_notifications
    DROP CONSTRAINT chk_account_notifications_type,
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
        'BID_NOTICE_CANCELLED',
        'BID_NOTICE_REANNOUNCED',
        'BID_NOTICE_RESULT_COMPLETED',
        'BID_NOTICE_DEADLINE_REMINDER',
        'ADMIN_DIRECT_NOTIFICATION'
    )) NOT VALID;
