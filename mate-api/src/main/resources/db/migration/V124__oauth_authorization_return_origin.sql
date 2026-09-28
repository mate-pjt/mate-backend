ALTER TABLE oauth_authorization_transactions
    ADD COLUMN return_origin VARCHAR(2048) NOT NULL;

COMMENT ON COLUMN oauth_authorization_transactions.return_origin
    IS '로그인 시작 시 허용 목록으로 검증한 프론트 복귀 주소.';

ALTER TABLE oauth_authorization_transactions
    ADD CONSTRAINT chk_oauth_authorization_transactions_return_origin
    CHECK (
        btrim(return_origin) <> ''
        AND return_origin = btrim(return_origin)
    );
