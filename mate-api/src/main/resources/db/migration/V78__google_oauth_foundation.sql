-- Account의 로그인 이메일과 분리해 외부 인증 제공자가 보장하는 변경되지 않는 subject를 저장한다.
CREATE TABLE account_social_identities (
    id BIGSERIAL PRIMARY KEY,
    account_id BIGINT NOT NULL,
    provider VARCHAR(20) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    last_authenticated_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_account_social_identities_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT uq_account_social_identities_provider_subject UNIQUE (provider, subject),
    CONSTRAINT uq_account_social_identities_account_provider UNIQUE (account_id, provider),
    CONSTRAINT chk_account_social_identities_provider CHECK (provider IN ('GOOGLE')),
    CONSTRAINT chk_account_social_identities_subject CHECK (btrim(subject) <> ''),
    CONSTRAINT chk_account_social_identities_times CHECK (
        last_authenticated_at >= created_at
        AND updated_at >= created_at
    )
);

CREATE INDEX idx_account_social_identities_account
    ON account_social_identities(account_id, provider, id);

-- 이메일은 identity가 아닌 가입 시점 연락용 snapshot으로 보존한다.
ALTER TABLE accounts
    DROP CONSTRAINT accounts_email_key,
    ALTER COLUMN email TYPE VARCHAR(254),
    ALTER COLUMN name TYPE VARCHAR(50),
    ALTER COLUMN profile_image_url TYPE VARCHAR(2048),
    ADD COLUMN birth_date DATE,
    ADD CONSTRAINT chk_accounts_name_profile CHECK (
        (name IS NULL OR (name = btrim(name) AND name <> '' AND name !~ '[[:cntrl:]]'))
        AND (
            profile_image_url IS NULL
            OR (
                profile_image_url = btrim(profile_image_url)
                AND profile_image_url <> ''
                AND profile_image_url !~ '[[:cntrl:]]'
            )
        )
    );

CREATE INDEX idx_accounts_email_snapshot
    ON accounts(email, id)
    WHERE deleted_at IS NULL;

-- 현재 필수 약관 코드와 버전은 이 catalog만 단일 원천으로 사용한다.
CREATE TABLE agreement_terms (
    code VARCHAR(50) NOT NULL,
    version VARCHAR(30) NOT NULL,
    title VARCHAR(100) NOT NULL,
    required BOOLEAN NOT NULL,
    is_current BOOLEAN NOT NULL,
    published_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_agreement_terms PRIMARY KEY (code, version),
    CONSTRAINT chk_agreement_terms_code CHECK (code IN ('TERMS_OF_SERVICE', 'PRIVACY_POLICY')),
    CONSTRAINT chk_agreement_terms_values CHECK (
        version = btrim(version)
        AND version <> ''
        AND title = btrim(title)
        AND title <> ''
        AND version !~ '[[:cntrl:]]'
        AND title !~ '[[:cntrl:]]'
    )
);

CREATE UNIQUE INDEX uq_agreement_terms_current_code
    ON agreement_terms(code)
    WHERE is_current;

INSERT INTO agreement_terms (code, version, title, required, is_current, published_at, created_at)
VALUES
    ('TERMS_OF_SERVICE', 'v1', '서비스 이용약관', TRUE, TRUE, TIMESTAMPTZ '2026-08-24 00:00:00+09', CURRENT_TIMESTAMP),
    ('PRIVACY_POLICY', 'v1', '개인정보 처리방침', TRUE, TRUE, TIMESTAMPTZ '2026-08-24 00:00:00+09', CURRENT_TIMESTAMP);

-- Account별 동의 사실은 당시 약관 코드·버전과 시각을 변경하지 않는 증거로 저장한다.
CREATE TABLE account_agreement_acceptances (
    account_id BIGINT NOT NULL,
    agreement_code VARCHAR(50) NOT NULL,
    agreement_version VARCHAR(30) NOT NULL,
    accepted_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT pk_account_agreement_acceptances PRIMARY KEY (account_id, agreement_code, agreement_version),
    CONSTRAINT fk_account_agreement_acceptances_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_account_agreement_acceptances_term
        FOREIGN KEY (agreement_code, agreement_version) REFERENCES agreement_terms(code, version) ON DELETE RESTRICT
);

CREATE INDEX idx_account_agreement_acceptances_term
    ON account_agreement_acceptances(agreement_code, agreement_version, account_id);

-- Google callback과 가입 완료 사이에서만 profile snapshot과 ticket digest를 보존한다.
CREATE TABLE social_signup_transactions (
    id UUID PRIMARY KEY,
    provider VARCHAR(20) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    token_digest VARCHAR(255),
    verified_email VARCHAR(254) NOT NULL,
    suggested_name VARCHAR(200),
    profile_image_url VARCHAR(2048),
    return_to VARCHAR(2048) NOT NULL,
    status VARCHAR(20) NOT NULL,
    failure_reason VARCHAR(50),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_social_signup_transactions_token_digest UNIQUE (token_digest),
    CONSTRAINT chk_social_signup_transactions_provider CHECK (provider IN ('GOOGLE')),
    CONSTRAINT chk_social_signup_transactions_values CHECK (
        btrim(subject) <> ''
        AND verified_email = lower(btrim(verified_email))
        AND verified_email <> ''
        AND return_to = btrim(return_to)
        AND left(return_to, 1) = '/'
        AND left(return_to, 2) <> '//'
        AND position(E'\\' in return_to) = 0
        AND (suggested_name IS NULL OR (suggested_name = btrim(suggested_name) AND suggested_name <> ''))
        AND (
            profile_image_url IS NULL
            OR (profile_image_url = btrim(profile_image_url) AND profile_image_url <> '')
        )
    ),
    CONSTRAINT chk_social_signup_transactions_expiration CHECK (expires_at > issued_at),
    CONSTRAINT chk_social_signup_transactions_lifecycle CHECK (
        (
            status = 'PENDING'
            AND token_digest IS NOT NULL
            AND failure_reason IS NULL
            AND consumed_at IS NULL
            AND failed_at IS NULL
        )
        OR (
            status = 'CONSUMED'
            AND token_digest IS NULL
            AND failure_reason IS NULL
            AND consumed_at IS NOT NULL
            AND consumed_at >= issued_at
            AND failed_at IS NULL
        )
        OR (
            status IN ('FAILED', 'REPLACED')
            AND token_digest IS NULL
            AND failure_reason IS NOT NULL
            AND consumed_at IS NULL
            AND failed_at IS NOT NULL
            AND failed_at >= issued_at
        )
    )
);

CREATE UNIQUE INDEX uq_social_signup_transactions_pending_subject
    ON social_signup_transactions(provider, subject)
    WHERE status = 'PENDING';

CREATE INDEX idx_social_signup_transactions_expires
    ON social_signup_transactions(expires_at, id);
CREATE INDEX idx_social_signup_transactions_terminal
    ON social_signup_transactions((COALESCE(consumed_at, failed_at)), id)
    WHERE status IN ('CONSUMED', 'FAILED', 'REPLACED');

-- Google callback을 한 번만 처리하기 위한 요청 상태와 원문을 복구할 수 없는 검증값을 저장한다.
-- PKCE verifier만 callback code 교환에 필요하므로 runtime key로 암호화하며 claim과 동시에 제거한다.
CREATE TABLE oauth_authorization_transactions (
    id UUID PRIMARY KEY,
    provider VARCHAR(20) NOT NULL,
    state_digest VARCHAR(255) NOT NULL,
    browser_binding_digest VARCHAR(255) NOT NULL,
    nonce_digest VARCHAR(255) NOT NULL,
    encrypted_pkce_verifier TEXT,
    return_to VARCHAR(2048) NOT NULL,
    status VARCHAR(20) NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    claimed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    failed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_oauth_authorization_transactions_state_digest UNIQUE (state_digest),
    CONSTRAINT chk_oauth_authorization_transactions_provider CHECK (provider IN ('GOOGLE')),
    CONSTRAINT chk_oauth_authorization_transactions_digests CHECK (
        btrim(state_digest) <> ''
        AND btrim(browser_binding_digest) <> ''
        AND btrim(nonce_digest) <> ''
    ),
    CONSTRAINT chk_oauth_authorization_transactions_return_to CHECK (
        btrim(return_to) <> ''
        AND left(return_to, 1) = '/'
        AND left(return_to, 2) <> '//'
        AND position(E'\\' in return_to) = 0
    ),
    CONSTRAINT chk_oauth_authorization_transactions_expiration CHECK (expires_at > issued_at),
    CONSTRAINT chk_oauth_authorization_transactions_lifecycle CHECK (
        (
            status = 'PENDING'
            AND encrypted_pkce_verifier IS NOT NULL
            AND claimed_at IS NULL
            AND completed_at IS NULL
            AND failed_at IS NULL
        )
        OR (
            status = 'CLAIMED'
            AND encrypted_pkce_verifier IS NULL
            AND claimed_at IS NOT NULL
            AND claimed_at >= issued_at
            AND completed_at IS NULL
            AND failed_at IS NULL
        )
        OR (
            status = 'COMPLETED'
            AND encrypted_pkce_verifier IS NULL
            AND claimed_at IS NOT NULL
            AND completed_at IS NOT NULL
            AND completed_at >= claimed_at
            AND failed_at IS NULL
        )
        OR (
            status = 'FAILED'
            AND encrypted_pkce_verifier IS NULL
            AND claimed_at IS NOT NULL
            AND completed_at IS NULL
            AND failed_at IS NOT NULL
            AND failed_at >= claimed_at
        )
    )
);

CREATE INDEX idx_oauth_authorization_transactions_expires
    ON oauth_authorization_transactions(expires_at, id);
CREATE INDEX idx_oauth_authorization_transactions_terminal
    ON oauth_authorization_transactions((COALESCE(completed_at, failed_at, expires_at)), id)
    WHERE status IN ('COMPLETED', 'FAILED');

-- 고객 로컬 credential·이메일 인증 flow는 소셜 identity 전환과 함께 최종 schema에서 제거한다.
DROP TABLE signup_grants;
DROP TABLE email_verification_challenges;
DROP TABLE auth_rate_limit_counters;

ALTER TABLE accounts
    DROP COLUMN password_hash;
