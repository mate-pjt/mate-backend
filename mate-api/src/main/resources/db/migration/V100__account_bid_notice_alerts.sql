-- 계정과 공고마다 한 행을 유지하고 해제 이력을 남겨 재등록 이후 사건만 알림 대상으로 삼는다.
CREATE TABLE account_bid_notice_alerts (
    account_id BIGINT NOT NULL,
    bid_notice_id BIGINT NOT NULL,
    registered_at TIMESTAMPTZ NOT NULL,
    disabled_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_account_bid_notice_alerts PRIMARY KEY (account_id, bid_notice_id),
    CONSTRAINT fk_account_bid_notice_alerts_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_account_bid_notice_alerts_bid_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE RESTRICT,
    CONSTRAINT chk_account_bid_notice_alerts_times CHECK (
        created_at <= registered_at
        AND registered_at <= updated_at
        AND (disabled_at IS NULL OR (registered_at <= disabled_at AND disabled_at <= updated_at))
    )
);

-- 활성 관리 목록은 계정으로 좁힌 뒤 등록 최신순으로 공고를 읽는다.
CREATE INDEX idx_account_bid_notice_alerts_active
    ON account_bid_notice_alerts(account_id, registered_at DESC, bid_notice_id DESC)
    WHERE disabled_at IS NULL;

-- 기존 작성자는 type+resource 멱등성을 유지하고, 새 작성자는 사건별 key로 같은 자원 사건을 나눌 수 있다.
ALTER TABLE account_notifications
    ADD COLUMN deduplication_key VARCHAR(255),
    ADD COLUMN title_snapshot VARCHAR(300),
    ADD COLUMN body_snapshot VARCHAR(5000),
    ADD COLUMN action_path_snapshot VARCHAR(1000);

UPDATE account_notifications
SET deduplication_key = type || ':' || resource_id;

ALTER TABLE account_notifications
    ALTER COLUMN deduplication_key SET NOT NULL,
    DROP CONSTRAINT uq_account_notifications_fact,
    ADD CONSTRAINT uq_account_notifications_deduplication
        UNIQUE (account_id, deduplication_key),
    ADD CONSTRAINT chk_account_notifications_deduplication_key
        CHECK (btrim(deduplication_key) <> ''),
    -- 발송 당시 이동 경로는 앱 내부 절대 경로만 보관해 외부 URL로 바뀌지 않게 한다.
    ADD CONSTRAINT chk_account_notifications_action_path CHECK (
        action_path_snapshot IS NULL
        OR (
            left(action_path_snapshot, 1) = '/'
            AND (action_path_snapshot = '/' OR left(action_path_snapshot, 2) <> '//')
            AND action_path_snapshot !~ '[[:space:][:cntrl:]]'
            -- 브라우저가 역슬래시나 중첩 percent-encoding을 slash로 정규화해 외부 host로 바꾸지 못하게 한다.
            AND position(chr(92) IN action_path_snapshot) = 0
            AND action_path_snapshot !~* '%(25)*(2f|5c)'
            AND position('://' IN action_path_snapshot) = 0
        )
    );
