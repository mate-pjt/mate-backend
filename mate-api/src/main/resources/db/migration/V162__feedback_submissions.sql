-- 의견 접수 키는 계정 안에서만 유일하다. 같은 요청을 재전송해도 접수 내역은 하나만 남는다.
CREATE TABLE feedback_submissions (
    account_id BIGINT NOT NULL REFERENCES accounts(id) ON DELETE RESTRICT,
    request_id UUID NOT NULL,
    message TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, request_id),
    CONSTRAINT chk_feedback_submissions_message CHECK (char_length(message) BETWEEN 1 AND 2000 AND btrim(message) <> '')
);
