-- 네이버 로그인·가입을 위해 로그인 시도, 가입 후보, 연결된 소셜 계정에 NAVER 공급자를 허용한다.
ALTER TABLE oauth_authorization_transactions
    DROP CONSTRAINT chk_oauth_authorization_transactions_provider,
    ADD CONSTRAINT chk_oauth_authorization_transactions_provider CHECK (provider IN ('GOOGLE', 'NAVER'));

ALTER TABLE social_signup_transactions
    DROP CONSTRAINT chk_social_signup_transactions_provider,
    ADD CONSTRAINT chk_social_signup_transactions_provider CHECK (provider IN ('GOOGLE', 'NAVER'));

ALTER TABLE account_social_identities
    DROP CONSTRAINT chk_account_social_identities_provider,
    ADD CONSTRAINT chk_account_social_identities_provider CHECK (provider IN ('GOOGLE', 'NAVER'));
