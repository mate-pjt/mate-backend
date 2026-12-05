-- 같은 Google 로그인 시도 표를 사용자 로그인과 관리자 로그인이 함께 쓰므로, 시도마다 어느 로그인인지 남긴다.
-- 상수 기본값이라 PostgreSQL은 기존 행을 다시 쓰지 않고, 기존 행은 모두 사용자 로그인(USER_LOGIN)으로 읽힌다.
ALTER TABLE oauth_authorization_transactions
    ADD COLUMN purpose VARCHAR(20) NOT NULL DEFAULT 'USER_LOGIN',
    ADD CONSTRAINT chk_oauth_authorization_transactions_purpose CHECK (purpose IN ('USER_LOGIN', 'ADMIN_LOGIN'));
COMMENT ON COLUMN oauth_authorization_transactions.purpose IS
    'USER_LOGIN은 서비스 사용자 로그인, ADMIN_LOGIN은 관리자 화면 로그인. 콜백은 자기 목적의 시도만 처리해 서로의 시도를 쓸 수 없다.';
