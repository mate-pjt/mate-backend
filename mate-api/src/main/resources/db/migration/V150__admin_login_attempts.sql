-- 관리자 로그인 시도 기록. IP별 실패 횟수 제한과 로그인 감사에 함께 쓴다. 입력한 아이디·비밀번호 원문은 저장하지 않는다.
CREATE TABLE admin_login_attempts (
    id BIGSERIAL PRIMARY KEY,
    admin_account_id BIGINT,
    client_ip VARCHAR(45) NOT NULL,
    result VARCHAR(30) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_admin_login_attempts_account FOREIGN KEY (admin_account_id) REFERENCES admin_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_admin_login_attempts_result CHECK (
        result IN ('SUCCEEDED', 'FAILED', 'LOCKED', 'RATE_LIMITED', 'PASSWORD_CHANGE_REQUIRED', 'TEMPORARY_EXPIRED')
    )
);
COMMENT ON TABLE admin_login_attempts IS '관리자 로그인·첫 비밀번호 설정 시도 기록. 입력한 아이디 원문은 비밀번호를 잘못 넣은 실수가 남을 수 있어 저장하지 않는다.';
COMMENT ON COLUMN admin_login_attempts.admin_account_id IS '입력한 아이디로 비밀번호가 있는 계정을 찾았을 때만 값이 있다.';
COMMENT ON COLUMN admin_login_attempts.client_ip IS '신뢰 프록시 설정을 거친 요청 주소. IP별 실패 횟수 제한의 기준이다.';
COMMENT ON COLUMN admin_login_attempts.result IS 'SUCCEEDED 성공, FAILED 아이디·비밀번호 틀림 또는 로그인할 수 없는 계정, LOCKED 잠긴 계정, RATE_LIMITED IP 제한, PASSWORD_CHANGE_REQUIRED 임시 비밀번호로 로그인 시도, TEMPORARY_EXPIRED 만료된 임시 비밀번호.';
CREATE INDEX idx_admin_login_attempts_ip_time ON admin_login_attempts (client_ip, occurred_at);
