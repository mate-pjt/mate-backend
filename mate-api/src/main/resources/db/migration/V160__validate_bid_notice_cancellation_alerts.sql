-- 제약을 교체한 트랜잭션이 끝난 뒤 기존 공고 사건과 계정 알림도 검증한다.
ALTER TABLE bid_notice_alert_events
    VALIDATE CONSTRAINT chk_bn_alert_event_type,
    VALIDATE CONSTRAINT chk_bn_alert_event_references;

ALTER TABLE account_notifications
    VALIDATE CONSTRAINT chk_account_notifications_type;
