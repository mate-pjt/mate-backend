-- 이메일 인증번호의 발송·검증 수명주기와 코드 digest만 보존한다.
CREATE TABLE email_verification_challenges (
    id UUID PRIMARY KEY,
    email VARCHAR(100) NOT NULL,
    code_digest VARCHAR(255),
    status VARCHAR(30) NOT NULL,
    failed_attempt_count INTEGER NOT NULL DEFAULT 0,
    requested_at TIMESTAMPTZ NOT NULL,
    sent_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_email_verification_challenges_email
        CHECK (email = lower(btrim(email)) AND btrim(email) <> ''),
    CONSTRAINT chk_email_verification_challenges_status
        CHECK (status IN (
            'PENDING_SEND', 'SENT', 'VERIFIED', 'SEND_FAILED',
            'SUPERSEDED', 'EXPIRED', 'LOCKED'
        )),
    CONSTRAINT chk_email_verification_challenges_attempts
        CHECK (failed_attempt_count BETWEEN 0 AND 5),
    CONSTRAINT chk_email_verification_challenges_code_digest
        CHECK (code_digest IS NULL OR btrim(code_digest) <> ''),
    CONSTRAINT chk_email_verification_challenges_lifecycle
        CHECK (
            (
                status = 'PENDING_SEND'
                AND code_digest IS NOT NULL
                AND failed_attempt_count = 0
                AND sent_at IS NULL
                AND expires_at IS NULL
                AND completed_at IS NULL
            )
            OR
            (
                status = 'SENT'
                AND code_digest IS NOT NULL
                AND failed_attempt_count < 5
                AND sent_at IS NOT NULL
                AND sent_at >= requested_at
                AND expires_at > sent_at
                AND completed_at IS NULL
            )
            OR
            (
                status = 'VERIFIED'
                AND code_digest IS NULL
                AND failed_attempt_count < 5
                AND sent_at IS NOT NULL
                AND sent_at >= requested_at
                AND expires_at > sent_at
                AND completed_at IS NOT NULL
                AND completed_at >= sent_at
                AND completed_at < expires_at
            )
            OR
            (
                status = 'SEND_FAILED'
                AND code_digest IS NULL
                AND failed_attempt_count = 0
                AND sent_at IS NULL
                AND expires_at IS NULL
                AND completed_at IS NOT NULL
                AND completed_at >= requested_at
            )
            OR
            (
                status = 'SUPERSEDED'
                AND code_digest IS NULL
                AND failed_attempt_count < 5
                AND completed_at IS NOT NULL
                AND completed_at >= requested_at
                AND (
                    (sent_at IS NULL AND expires_at IS NULL)
                    OR (
                        sent_at IS NOT NULL
                        AND sent_at >= requested_at
                        AND expires_at > sent_at
                        AND completed_at >= sent_at
                    )
                )
            )
            OR
            (
                status = 'EXPIRED'
                AND code_digest IS NULL
                AND failed_attempt_count < 5
                AND sent_at IS NOT NULL
                AND sent_at >= requested_at
                AND expires_at > sent_at
                AND completed_at IS NOT NULL
                AND completed_at >= expires_at
            )
            OR
            (
                status = 'LOCKED'
                AND code_digest IS NULL
                AND failed_attempt_count = 5
                AND sent_at IS NOT NULL
                AND sent_at >= requested_at
                AND expires_at > sent_at
                AND completed_at IS NOT NULL
                AND completed_at >= sent_at
                AND completed_at < expires_at
            )
        )
);

CREATE INDEX idx_email_verification_challenges_email_requested
    ON email_verification_challenges(email, requested_at DESC, id);
CREATE INDEX idx_email_verification_challenges_status_expires
    ON email_verification_challenges(status, expires_at, id);
CREATE INDEX idx_email_verification_challenges_pending_cleanup
    ON email_verification_challenges(requested_at, id)
    WHERE status = 'PENDING_SEND';
CREATE INDEX idx_email_verification_challenges_terminal_cleanup
    ON email_verification_challenges(completed_at, id)
    WHERE status IN ('VERIFIED', 'SEND_FAILED', 'SUPERSEDED', 'EXPIRED', 'LOCKED');

-- 이메일·IP 원문 대신 HMAC subject digest별 제한 window와 다음 허용 시각을 저장한다.
CREATE TABLE auth_rate_limit_counters (
    scope VARCHAR(40) NOT NULL,
    subject_digest VARCHAR(255) NOT NULL,
    window_started_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    attempt_count INTEGER NOT NULL,
    next_allowed_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT auth_rate_limit_counters_pkey PRIMARY KEY (scope, subject_digest),
    CONSTRAINT chk_auth_rate_limit_counters_scope
        CHECK (scope IN (
            'EMAIL_SEND_COOLDOWN', 'EMAIL_SEND_HOURLY', 'EMAIL_SEND_DAILY',
            'IP_SEND_HOURLY', 'IP_SEND_DAILY', 'IP_VERIFICATION_FAILURE',
            'EMAIL_IP_LOGIN_ATTEMPT', 'EMAIL_IP_LOGIN_FAILURE',
            'IP_LOGIN_ATTEMPT', 'IP_LOGIN_FAILURE'
        )),
    CONSTRAINT chk_auth_rate_limit_counters_subject
        CHECK (btrim(subject_digest) <> ''),
    CONSTRAINT chk_auth_rate_limit_counters_window
        CHECK (
            attempt_count >= 0
            AND expires_at > window_started_at
            AND (next_allowed_at IS NULL OR next_allowed_at >= window_started_at)
        )
);

CREATE INDEX idx_auth_rate_limit_counters_expires
    ON auth_rate_limit_counters(expires_at, scope, subject_digest);

-- 인증번호 확인 성공으로 얻은 일회용 가입 권한은 소비와 무효화를 구분한다.
CREATE TABLE signup_grants (
    id UUID PRIMARY KEY,
    verification_challenge_id UUID NOT NULL,
    email VARCHAR(100) NOT NULL,
    token_digest VARCHAR(255),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    invalidated_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_signup_grants_verification_challenge UNIQUE (verification_challenge_id),
    CONSTRAINT uq_signup_grants_token_digest UNIQUE (token_digest),
    CONSTRAINT fk_signup_grants_verification_challenge
        FOREIGN KEY (verification_challenge_id)
        REFERENCES email_verification_challenges(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_signup_grants_email
        CHECK (email = lower(btrim(email)) AND btrim(email) <> ''),
    CONSTRAINT chk_signup_grants_expiration
        CHECK (expires_at > issued_at),
    CONSTRAINT chk_signup_grants_token_digest
        CHECK (token_digest IS NULL OR btrim(token_digest) <> ''),
    CONSTRAINT chk_signup_grants_lifecycle
        CHECK (
            (
                token_digest IS NOT NULL
                AND consumed_at IS NULL
                AND invalidated_at IS NULL
            )
            OR
            (
                token_digest IS NULL
                AND consumed_at IS NOT NULL
                AND consumed_at >= issued_at
                AND consumed_at < expires_at
                AND invalidated_at IS NULL
            )
            OR
            (
                token_digest IS NULL
                AND consumed_at IS NULL
                AND invalidated_at IS NOT NULL
                AND invalidated_at >= issued_at
            )
        )
);

-- 같은 이메일에는 인증번호 확인으로 생성된 사용 가능한 가입 권한을 하나만 둔다.
CREATE UNIQUE INDEX uq_signup_grants_active_email
    ON signup_grants(email)
    WHERE token_digest IS NOT NULL AND consumed_at IS NULL AND invalidated_at IS NULL;
CREATE INDEX idx_signup_grants_expires
    ON signup_grants(expires_at, id);
CREATE INDEX idx_signup_grants_terminal_cleanup
    ON signup_grants((COALESCE(consumed_at, invalidated_at, expires_at)), id);

-- 고객 Account의 WEB refresh secret과 절대 만료, 폐기 사유를 세션 이력으로 보존한다.
CREATE TABLE account_login_sessions (
    id UUID PRIMARY KEY,
    account_id BIGINT NOT NULL,
    client_type VARCHAR(20) NOT NULL,
    refresh_token_digest VARCHAR(255),
    refresh_expires_at TIMESTAMPTZ NOT NULL,
    last_refreshed_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    revoke_reason VARCHAR(40),
    replaced_by_session_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_account_login_sessions_refresh_digest UNIQUE (refresh_token_digest),
    CONSTRAINT fk_account_login_sessions_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_account_login_sessions_replacement
        FOREIGN KEY (replaced_by_session_id)
        REFERENCES account_login_sessions(id)
        ON DELETE RESTRICT
        DEFERRABLE INITIALLY DEFERRED,
    CONSTRAINT chk_account_login_sessions_client_type
        CHECK (client_type IN ('WEB')),
    CONSTRAINT chk_account_login_sessions_revoke_reason
        CHECK (revoke_reason IN (
            'USER_LOGOUT', 'REPLACED_BY_NEW_LOGIN', 'REFRESH_TOKEN_MISMATCH',
            'REFRESH_TOKEN_EXPIRED', 'ACCOUNT_SUSPENDED', 'ACCOUNT_WITHDRAWN'
        )),
    CONSTRAINT chk_account_login_sessions_refresh_token_digest
        CHECK (refresh_token_digest IS NULL OR btrim(refresh_token_digest) <> ''),
    CONSTRAINT chk_account_login_sessions_times
        CHECK (
            refresh_expires_at > created_at
            AND last_refreshed_at >= created_at
            AND last_refreshed_at < refresh_expires_at
        ),
    CONSTRAINT chk_account_login_sessions_lifecycle
        CHECK (
            (
                refresh_token_digest IS NOT NULL
                AND revoked_at IS NULL
                AND revoke_reason IS NULL
                AND replaced_by_session_id IS NULL
            )
            OR
            (
                refresh_token_digest IS NULL
                AND revoked_at IS NOT NULL
                AND revoked_at >= last_refreshed_at
                AND revoke_reason IS NOT NULL
                AND (
                    (
                        revoke_reason = 'REPLACED_BY_NEW_LOGIN'
                        AND replaced_by_session_id IS NOT NULL
                        AND replaced_by_session_id <> id
                    )
                    OR (revoke_reason <> 'REPLACED_BY_NEW_LOGIN' AND replaced_by_session_id IS NULL)
                )
            )
        )
);

-- 시간 경과는 partial unique 조건에 넣지 않고 만료 시 명시적으로 폐기한다.
CREATE UNIQUE INDEX uq_account_login_sessions_active_web
    ON account_login_sessions(account_id, client_type)
    WHERE refresh_token_digest IS NOT NULL AND revoked_at IS NULL;
CREATE INDEX idx_account_login_sessions_account_history
    ON account_login_sessions(account_id, created_at DESC, id);
CREATE INDEX idx_account_login_sessions_active_lookup
    ON account_login_sessions(id, account_id)
    WHERE refresh_token_digest IS NOT NULL AND revoked_at IS NULL;
CREATE INDEX idx_account_login_sessions_refresh_expires
    ON account_login_sessions(refresh_expires_at, id);
CREATE INDEX idx_account_login_sessions_revoked_cleanup
    ON account_login_sessions(revoked_at, id)
    WHERE revoked_at IS NOT NULL;
CREATE INDEX idx_account_login_sessions_replaced_by
    ON account_login_sessions(replaced_by_session_id)
    WHERE replaced_by_session_id IS NOT NULL;
