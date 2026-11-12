-- 계정의 현재 공고 상세 알림과 야간 알림 선택만 저장한다. 행이 없는 계정은 상세 ON, 야간 OFF다.
CREATE TABLE account_notification_settings (
    account_id BIGINT PRIMARY KEY REFERENCES accounts(id),
    detail_alerts_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    night_alerts_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
