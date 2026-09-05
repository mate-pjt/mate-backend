-- 재공고 여부와 원문이 명시한 이전 공고번호는 현재 공고 상태와 분리해 이력으로 보존한다.
ALTER TABLE bid_notices
    ADD COLUMN is_reannouncement BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN previous_bid_notice_no VARCHAR(20),
    ADD COLUMN previous_bid_notice_id BIGINT,
    ADD CONSTRAINT fk_bid_notices_previous_notice
        FOREIGN KEY (previous_bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_bid_notices_previous_notice_not_self
        CHECK (previous_bid_notice_id IS NULL OR previous_bid_notice_id <> id),
    ADD CONSTRAINT chk_bid_notices_reannouncement_history CHECK (
        is_reannouncement = TRUE
        OR (previous_bid_notice_no IS NULL AND previous_bid_notice_id IS NULL)
    ),
    ADD CONSTRAINT chk_bid_notices_previous_notice_no
        CHECK (
            previous_bid_notice_no IS NULL
            OR (
                btrim(previous_bid_notice_no) = previous_bid_notice_no
                AND previous_bid_notice_no <> ''
                AND previous_bid_notice_no !~ '[[:space:][:cntrl:]]'
            )
        );

-- 아직 이전 공고를 찾지 못한 재공고는 정확한 원문 번호로 다시 연결할 수 있게 한다.
CREATE INDEX idx_bid_notices_unresolved_previous_notice
    ON bid_notices(previous_bid_notice_no, id)
    WHERE is_reannouncement = TRUE
      AND previous_bid_notice_no IS NOT NULL
      AND previous_bid_notice_id IS NULL
      AND deleted_at IS NULL;

CREATE INDEX idx_bid_notices_previous_notice
    ON bid_notices(previous_bid_notice_id, id)
    WHERE previous_bid_notice_id IS NOT NULL;

-- 계정별 전달 행과 분리해 정정·재공고·개찰 실행마다 한 번 발생한 업무 사건을 보존한다.
CREATE TABLE bid_notice_alert_events (
    id BIGSERIAL PRIMARY KEY,
    event_type VARCHAR(40) NOT NULL,
    followed_bid_notice_id BIGINT NOT NULL,
    target_bid_notice_id BIGINT NOT NULL,
    bid_notice_result_id BIGINT,
    deduplication_key VARCHAR(255) NOT NULL,
    source_occurred_at TIMESTAMPTZ NOT NULL,
    detected_at TIMESTAMPTZ NOT NULL,
    title_snapshot VARCHAR(300) NOT NULL,
    body_snapshot VARCHAR(5000) NOT NULL,
    action_path_snapshot VARCHAR(1000) NOT NULL,
    dispatched_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_alert_event_followed_notice
        FOREIGN KEY (followed_bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_alert_event_target_notice
        FOREIGN KEY (target_bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_alert_event_result_notice
        FOREIGN KEY (bid_notice_result_id, target_bid_notice_id)
        REFERENCES bid_notice_results(id, bid_notice_id) ON DELETE RESTRICT,
    CONSTRAINT uq_bn_alert_event_deduplication UNIQUE (deduplication_key),
    CONSTRAINT chk_bn_alert_event_type
        CHECK (event_type IN ('CORRECTED', 'REANNOUNCED', 'RESULT_COMPLETED')),
    -- 사건 종류마다 수신 기준 공고, 이동 대상 공고와 개찰 실행의 관계가 달라진다.
    CONSTRAINT chk_bn_alert_event_references CHECK (
        (
            event_type = 'CORRECTED'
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
    ),
    CONSTRAINT chk_bn_alert_event_times CHECK (
        source_occurred_at <= detected_at
        AND (dispatched_at IS NULL OR detected_at <= dispatched_at)
    ),
    CONSTRAINT chk_bn_alert_event_snapshots CHECK (
        btrim(deduplication_key) <> ''
        AND btrim(title_snapshot) <> ''
        AND btrim(body_snapshot) <> ''
    ),
    -- 이동 경로는 알림 API가 외부 URL이나 브라우저 정규화 우회 경로를 노출하지 않게 제한한다.
    CONSTRAINT chk_bn_alert_event_action_path CHECK (
        left(action_path_snapshot, 1) = '/'
        AND (action_path_snapshot = '/' OR left(action_path_snapshot, 2) <> '//')
        AND action_path_snapshot !~ '[[:space:][:cntrl:]]'
        AND position(chr(92) IN action_path_snapshot) = 0
        AND action_path_snapshot !~* '%(25)*(2f|5c)'
        AND position('://' IN action_path_snapshot) = 0
    )
);

CREATE INDEX idx_bn_alert_event_target_undispatched
    ON bid_notice_alert_events(target_bid_notice_id, id)
    WHERE dispatched_at IS NULL;

CREATE INDEX idx_bn_alert_event_followed
    ON bid_notice_alert_events(followed_bid_notice_id, id);

ALTER TABLE account_notifications
    DROP CONSTRAINT chk_account_notifications_type,
    ADD CONSTRAINT chk_account_notifications_type CHECK (
        type IN (
            'COMPANY_MEMBERSHIP_REQUEST_RECEIVED',
            'COMPANY_MEMBERSHIP_REQUEST_APPROVED',
            'COMPANY_MEMBERSHIP_REQUEST_REJECTED',
            'COMPANY_MEMBERSHIP_INVITATION_RECEIVED',
            'COMPANY_MERGE_REQUEST_RECEIVED',
            'COMPANY_MERGE_REJECTED',
            'COMPANY_MERGE_APPEAL_RECEIVED',
            'COMPANY_MERGE_INQUIRY_RECEIVED',
            'COMPANY_MERGE_CLEANUP_STARTED',
            'BID_NOTICE_CORRECTED',
            'BID_NOTICE_REANNOUNCED',
            'BID_NOTICE_RESULT_COMPLETED'
        )
    );
