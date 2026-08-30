-- 가입 이메일 snapshot과 분리된 알림 수신처만 보존하며 대체 이메일은 인증 완료 뒤에만 기록한다.
CREATE TABLE account_notification_email_settings (
    account_id BIGINT PRIMARY KEY,
    alternate_email VARCHAR(254),
    recipient_type VARCHAR(30) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_account_notification_email_settings_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_account_notification_email_settings_recipient_type
        CHECK (recipient_type IN ('SIGNUP_EMAIL', 'ALTERNATE_EMAIL')),
    CONSTRAINT chk_account_notification_email_settings_alternate_email
        CHECK (
            alternate_email IS NULL
            OR (
                alternate_email = lower(btrim(alternate_email))
                AND alternate_email <> ''
                AND alternate_email !~ '[[:cntrl:]]'
            )
        ),
    CONSTRAINT chk_account_notification_email_settings_selection
        CHECK (recipient_type = 'SIGNUP_EMAIL' OR alternate_email IS NOT NULL),
    CONSTRAINT chk_account_notification_email_settings_times
        CHECK (updated_at >= created_at)
);

-- 계정별 최신 인증 요청 하나만 두고 완료·실패 이력과 네 자리 인증번호 원문은 저장하지 않는다.
CREATE TABLE notification_email_verification_challenges (
    id UUID PRIMARY KEY,
    account_id BIGINT NOT NULL,
    target_email VARCHAR(254) NOT NULL,
    code_digest CHAR(43) NOT NULL,
    failed_attempt_count INTEGER NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_notification_email_verification_challenges_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_notification_email_verification_challenges_account UNIQUE (account_id),
    CONSTRAINT chk_notification_email_verification_challenges_email
        CHECK (
            target_email = lower(btrim(target_email))
            AND target_email <> ''
            AND target_email !~ '[[:cntrl:]]'
        ),
    CONSTRAINT chk_notification_email_verification_challenges_digest
        CHECK (code_digest ~ '^[A-Za-z0-9_-]{43}$'),
    CONSTRAINT chk_notification_email_verification_challenges_attempts
        CHECK (failed_attempt_count BETWEEN 0 AND 5),
    CONSTRAINT chk_notification_email_verification_challenges_times
        CHECK (expires_at > requested_at AND updated_at >= requested_at)
);
