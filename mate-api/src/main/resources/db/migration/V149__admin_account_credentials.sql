-- 관리자 로그인 비밀번호를 계정 표와 나눠 저장한다. 계정 하나에 비밀번호 행은 없거나 하나다. 행이 없으면 로그인할 수 없다.
CREATE TABLE admin_account_credentials (
    admin_account_id BIGINT PRIMARY KEY,
    password_hash VARCHAR(100) NOT NULL,
    password_kind VARCHAR(20) NOT NULL,
    temporary_expires_at TIMESTAMPTZ,
    failed_attempt_count INT NOT NULL DEFAULT 0,
    locked_until TIMESTAMPTZ,
    password_changed_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_admin_account_credentials_account FOREIGN KEY (admin_account_id) REFERENCES admin_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_admin_account_credentials_kind CHECK (password_kind IN ('TEMPORARY', 'PERMANENT')),
    CONSTRAINT chk_admin_account_credentials_temporary_expiry CHECK ((password_kind = 'TEMPORARY') = (temporary_expires_at IS NOT NULL)),
    CONSTRAINT chk_admin_account_credentials_failed_count CHECK (failed_attempt_count >= 0)
);
COMMENT ON TABLE admin_account_credentials IS '관리자 로그인 비밀번호와 실패 잠금 상태. 원문은 저장하지 않는다.';
COMMENT ON COLUMN admin_account_credentials.password_hash IS 'BCrypt 해시($2a$로 시작하는 60자).';
COMMENT ON COLUMN admin_account_credentials.password_kind IS 'TEMPORARY는 최고 관리자가 발급한 임시 비밀번호로 첫 로그인 때 바꿔야 한다. PERMANENT는 관리자가 직접 정한 비밀번호다.';
COMMENT ON COLUMN admin_account_credentials.temporary_expires_at IS '임시 비밀번호를 쓸 수 있는 마지막 시각. TEMPORARY일 때만 값이 있다.';
COMMENT ON COLUMN admin_account_credentials.failed_attempt_count IS '연속으로 틀린 횟수. 맞히거나 임시 비밀번호를 새로 발급하면 0이 된다.';
COMMENT ON COLUMN admin_account_credentials.locked_until IS '이 시각까지 로그인을 막는다. 임시 비밀번호를 새로 발급하면 풀린다.';

-- 이력 종류에 비밀번호 사건 두 개를 더한다. 기존 값은 그대로 허용하므로 바뀌는 행이 없다.
ALTER TABLE admin_account_events ALTER COLUMN action TYPE VARCHAR(30);
ALTER TABLE admin_account_events DROP CONSTRAINT chk_admin_account_events_action;
ALTER TABLE admin_account_events ADD CONSTRAINT chk_admin_account_events_action
    CHECK (action IN ('CREATED', 'ROLE_CHANGED', 'STATUS_CHANGED', 'TEMPORARY_PASSWORD_ISSUED', 'PASSWORD_CHANGED'));
COMMENT ON COLUMN admin_account_events.action IS 'CREATED는 추가, ROLE_CHANGED는 역할 변경, STATUS_CHANGED는 사용 상태 변경, TEMPORARY_PASSWORD_ISSUED는 임시 비밀번호 발급, PASSWORD_CHANGED는 비밀번호 변경.';
COMMENT ON COLUMN admin_accounts.email IS '관리자 로그인 아이디. 앞뒤 공백을 지우고 소문자로 바꾼 값만 저장해 같은 사람이 두 번 등록되지 않게 한다.';
