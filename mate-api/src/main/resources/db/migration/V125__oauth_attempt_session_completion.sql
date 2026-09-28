ALTER TABLE oauth_authorization_transactions
    ADD COLUMN authenticated_account_id BIGINT,
    ADD COLUMN session_completion_expires_at TIMESTAMPTZ,
    ADD COLUMN session_completed_at TIMESTAMPTZ;

COMMENT ON COLUMN oauth_authorization_transactions.authenticated_account_id
    IS 'Google 인증으로 확인한 기존 회원. 완료 API는 이 회원의 세션을 발급하며 요청에서 회원 ID를 받지 않는다.';
COMMENT ON COLUMN oauth_authorization_transactions.session_completion_expires_at
    IS 'Google 인증 완료 후 같은 시도 쿠키로 세션 발급을 요청할 수 있는 절대 만료 시각. 해당 시각부터 거절한다.';
COMMENT ON COLUMN oauth_authorization_transactions.session_completed_at
    IS '완료 API가 시도 쿠키를 소비하고 세션을 발급한 시각. 세션 생성과 같은 트랜잭션에서 한 번만 기록한다.';

-- 신규 가입 또는 아직 인증되지 않은 시도에는 기존 회원의 세션 발급 정보가 없다.
-- 원문 쿠키와 토큰을 저장하지 않으며, 소비 시각은 인증 완료 이상·완료 만료 미만이다.
ALTER TABLE oauth_authorization_transactions
    ADD CONSTRAINT chk_oauth_authorization_session_completion
    CHECK (
        (
            authenticated_account_id IS NULL
            AND session_completion_expires_at IS NULL
            AND session_completed_at IS NULL
        )
        OR (
            status = 'COMPLETED'
            AND completed_at IS NOT NULL
            AND authenticated_account_id IS NOT NULL
            AND authenticated_account_id > 0
            AND session_completion_expires_at IS NOT NULL
            AND session_completion_expires_at > completed_at
            AND (
                session_completed_at IS NULL
                OR (
                    session_completed_at >= completed_at
                    AND session_completed_at < session_completion_expires_at
                )
            )
        )
    );
