-- 관리자 화면(mate-admin)에 들어올 수 있는 운영자 이메일 허용 목록과 역할·사용 상태를 저장한다.
CREATE TABLE admin_accounts (
    id BIGSERIAL PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_admin_accounts_email UNIQUE (email),
    CONSTRAINT chk_admin_accounts_email_normalized CHECK (email <> '' AND email = lower(btrim(email))),
    CONSTRAINT chk_admin_accounts_role CHECK (role IN ('SUPER_ADMIN', 'OPERATOR')),
    CONSTRAINT chk_admin_accounts_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);
COMMENT ON TABLE admin_accounts IS '관리자 화면에 로그인할 수 있는 운영자 계정 허용 목록. 계정은 지우지 않고 DISABLED로 막는다.';
COMMENT ON COLUMN admin_accounts.email IS '운영자 Google 로그인 이메일. 앞뒤 공백을 지우고 소문자로 바꾼 값만 저장해 같은 사람이 두 번 등록되지 않게 한다.';
COMMENT ON COLUMN admin_accounts.role IS 'SUPER_ADMIN은 모든 관리자 화면과 관리자 계정 관리, OPERATOR는 관리자 계정 관리를 뺀 모든 관리자 화면을 쓴다.';
COMMENT ON COLUMN admin_accounts.status IS 'ACTIVE만 로그인할 수 있다. DISABLED는 기록을 남긴 채 접근만 막은 계정이다.';
COMMENT ON COLUMN admin_accounts.created_by IS '계정을 추가한 인증 주체(내부 토큰 또는 관리자 계정)의 이름.';
COMMENT ON CONSTRAINT uk_admin_accounts_email ON admin_accounts IS '동시에 같은 이메일을 추가해도 한 건만 저장되게 막는다.';

-- 관리자 계정의 추가·역할 변경·상태 변경을 누가 언제 했는지 남기는 이력. 행을 고치거나 지우지 않고 추가만 한다.
CREATE TABLE admin_account_events (
    id BIGSERIAL PRIMARY KEY,
    admin_account_id BIGINT NOT NULL,
    action VARCHAR(20) NOT NULL,
    role VARCHAR(20) NOT NULL,
    status VARCHAR(20) NOT NULL,
    actor_principal VARCHAR(100) NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_admin_account_events_account FOREIGN KEY (admin_account_id) REFERENCES admin_accounts (id) ON DELETE RESTRICT,
    CONSTRAINT chk_admin_account_events_action CHECK (action IN ('CREATED', 'ROLE_CHANGED', 'STATUS_CHANGED')),
    CONSTRAINT chk_admin_account_events_role CHECK (role IN ('SUPER_ADMIN', 'OPERATOR')),
    CONSTRAINT chk_admin_account_events_status CHECK (status IN ('ACTIVE', 'DISABLED'))
);
COMMENT ON TABLE admin_account_events IS '관리자 계정 변경 이력. 한 번의 변경 요청에서 바뀐 항목마다 한 행을 계정 변경과 같은 거래로 추가한다.';
COMMENT ON COLUMN admin_account_events.action IS 'CREATED는 추가, ROLE_CHANGED는 역할 변경, STATUS_CHANGED는 사용 상태 변경.';
COMMENT ON COLUMN admin_account_events.role IS '이 변경이 끝난 뒤의 역할.';
COMMENT ON COLUMN admin_account_events.status IS '이 변경이 끝난 뒤의 사용 상태.';
COMMENT ON COLUMN admin_account_events.actor_principal IS '변경을 요청한 인증 주체(내부 토큰 또는 관리자 계정)의 이름.';
CREATE INDEX idx_admin_account_events_account ON admin_account_events (admin_account_id, id);
