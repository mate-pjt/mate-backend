-- 가입 후보는 Google 인증에 성공한 로그인 시도의 ID와 쿠키 검증값을 그대로 사용한다.
-- 승인된 빈 DB 전제이며 기존 가입 행에 임의의 프론트 주소를 채우지 않는다.
ALTER TABLE social_signup_transactions
    ADD COLUMN return_origin VARCHAR(2048) NOT NULL;

COMMENT ON COLUMN social_signup_transactions.id
    IS 'Google 인증을 시작한 flowId와 같은 가입 후보 ID. Google 검증 성공 트랜잭션에서만 생성한다.';
COMMENT ON COLUMN social_signup_transactions.token_digest
    IS '로그인 시작 시도 쿠키의 binding digest. 가입 완료 또는 교체 시 제거한다.';
COMMENT ON COLUMN social_signup_transactions.return_origin
    IS '로그인 시작 때 검증해 저장한 프론트 주소. 가입 조회와 완료 요청의 Origin을 결합한다.';

ALTER TABLE social_signup_transactions
    ADD CONSTRAINT chk_social_signup_transactions_return_origin
    CHECK (btrim(return_origin) <> '' AND return_origin = btrim(return_origin));
