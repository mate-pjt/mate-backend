-- 같은 Google 로그인 시도 표를 사용자 로그인과 관리자 로그인이 함께 쓰므로, 시도마다 어느 로그인인지 남긴다.
-- 상수 기본값이라 PostgreSQL은 기존 행을 다시 쓰지 않고, 기존 행은 모두 사용자 로그인(USER_LOGIN)으로 읽힌다.
ALTER TABLE oauth_authorization_transactions
    ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'USER_LOGIN',
    ADD CONSTRAINT chk_oauth_authorization_transactions_purpose CHECK (purpose IN ('USER_LOGIN', 'ADMIN_LOGIN'));
COMMENT ON COLUMN oauth_authorization_transactions.purpose IS
    'USER_LOGIN은 서비스 사용자 로그인, ADMIN_LOGIN은 관리자 화면 로그인. 콜백은 자기 목적의 시도만 처리해 서로의 시도를 쓸 수 없다.';

-- 관리자 화면 로그인 세션. 사용자 로그인 세션과 완전히 분리하며, 브라우저 쿠키 원문은 저장하지 않고 검증값만 남긴다.
CREATE TABLE admin_sessions (
    id UUID PRIMARY KEY,
    admin_account_id BIGINT NOT NULL,
    token_digest VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT fk_admin_sessions_account FOREIGN KEY (admin_account_id) REFERENCES admin_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT uk_admin_sessions_token_digest UNIQUE (token_digest),
    CONSTRAINT chk_admin_sessions_expiration CHECK (expires_at > created_at),
    CONSTRAINT chk_admin_sessions_revoked CHECK (revoked_at IS NULL OR revoked_at >= created_at)
);
COMMENT ON TABLE admin_sessions IS '관리자 화면 로그인 세션. 요청마다 이 행과 관리자 계정을 함께 읽어, 계정이 막히거나 역할이 바뀌면 다음 요청부터 반영한다.';
COMMENT ON COLUMN admin_sessions.token_digest IS '세션 쿠키 원문의 SHA-256 검증값. 원문은 브라우저 HttpOnly 쿠키에만 있다.';
COMMENT ON COLUMN admin_sessions.expires_at IS '로그인 시각부터 정한 절대 만료 시각. 요청이 와도 늘어나지 않으며 이 시각부터 거절한다.';
COMMENT ON COLUMN admin_sessions.revoked_at IS '로그아웃하거나 계정이 사용 중지되어 세션을 끝낸 시각. 값이 있으면 다시 쓸 수 없다.';
CREATE INDEX idx_admin_sessions_open_account ON admin_sessions (admin_account_id) WHERE revoked_at IS NULL;
