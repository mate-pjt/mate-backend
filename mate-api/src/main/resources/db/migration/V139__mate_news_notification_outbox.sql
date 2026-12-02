-- 글의 최초 발행과 같은 거래에서 한 건만 생성하는 인앱 알림 대기 항목이다.
CREATE TABLE mate_news_notification_outbox (
    article_id BIGINT PRIMARY KEY REFERENCES mate_news_articles(id) ON DELETE RESTRICT,
    request_key UUID NOT NULL UNIQUE,
    title TEXT NOT NULL,
    body TEXT NOT NULL,
    action_path TEXT NOT NULL,
    publisher_principal TEXT NOT NULL CHECK (btrim(publisher_principal) <> ''),
    publisher_operator_id BIGINT CHECK (publisher_operator_id IS NULL OR publisher_operator_id > 0),
    state TEXT NOT NULL DEFAULT 'WAITING',
    failure_count INTEGER NOT NULL DEFAULT 0 CHECK (failure_count BETWEEN 0 AND 10),
    next_attempt_at TIMESTAMPTZ,
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    dispatch_id BIGINT REFERENCES admin_notification_dispatches(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_mate_news_outbox_content CHECK (admin_notification_content_valid(title, body, action_path)),
    CONSTRAINT chk_mate_news_outbox_state CHECK (
        (state = 'WAITING' AND next_attempt_at IS NOT NULL AND claim_token IS NULL AND lease_until IS NULL AND dispatch_id IS NULL)
        OR (state = 'CLAIMED' AND next_attempt_at IS NULL AND claim_token IS NOT NULL AND lease_until IS NOT NULL AND dispatch_id IS NULL)
        OR (state = 'ACCEPTED' AND next_attempt_at IS NULL AND claim_token IS NULL AND lease_until IS NULL AND dispatch_id IS NOT NULL)
        OR (state IN ('SKIPPED_NO_RECIPIENTS', 'FAILED') AND next_attempt_at IS NULL AND claim_token IS NULL AND lease_until IS NULL AND dispatch_id IS NULL)
    )
);
COMMENT ON COLUMN mate_news_notification_outbox.request_key IS '같은 최초 발행을 다시 처리할 때도 기존 관리자 발송 요청에서 사용하는 원래 UUID다.';
COMMENT ON COLUMN mate_news_notification_outbox.claim_token IS '현재 실행이 결과를 남길 수 있는 권한. 임대가 만료되어 다른 실행이 인수하면 기존 권한을 바꾼다.';
CREATE INDEX idx_mate_news_alert_waiting ON mate_news_notification_outbox(next_attempt_at, article_id) WHERE state = 'WAITING';
CREATE INDEX idx_mate_news_alert_claimed ON mate_news_notification_outbox(lease_until, article_id) WHERE state = 'CLAIMED';
