-- 보존할 member 데이터가 없다는 승인된 전제와 다르면 backfill 없이 구조를 바꾸지 않는다.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM members) THEN
        RAISE EXCEPTION 'V36 requires members to be empty; account membership restructuring has no backfill path';
    END IF;
END
$$;

DROP TABLE member_roles;
DROP TABLE roles;

-- 로그인 계정에서 회사 소속 정보를 분리하고 선택 프로필만 남긴다.
ALTER TABLE members RENAME TO accounts;
ALTER SEQUENCE members_id_seq RENAME TO accounts_id_seq;
ALTER TABLE accounts RENAME CONSTRAINT members_pkey TO accounts_pkey;
ALTER TABLE accounts RENAME CONSTRAINT members_email_key TO accounts_email_key;

ALTER TABLE accounts DROP CONSTRAINT fk_members_company;
ALTER TABLE accounts RENAME COLUMN password TO password_hash;
ALTER TABLE accounts RENAME COLUMN phone TO mobile_phone;
ALTER TABLE accounts
    DROP COLUMN company_id,
    DROP COLUMN job_title,
    DROP COLUMN department,
    DROP COLUMN office_phone,
    DROP COLUMN email_verified,
    ALTER COLUMN name DROP NOT NULL,
    ALTER COLUMN mobile_phone DROP NOT NULL,
    ADD COLUMN email_verified_at TIMESTAMPTZ,
    ADD CONSTRAINT chk_accounts_status
        CHECK (status IN ('ACTIVE', 'SUSPENDED', 'WITHDRAWN'));

-- 고객 계정과 분리된 Mate 내부 운영자의 최소 자격 증명과 표시 이름을 보존한다.
CREATE TABLE platform_operators (
    id BIGSERIAL NOT NULL,
    login_id VARCHAR(100) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    name VARCHAR(50) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT platform_operators_pkey PRIMARY KEY (id),
    CONSTRAINT uq_platform_operators_login_id UNIQUE (login_id),
    CONSTRAINT chk_platform_operators_login_id CHECK (
        btrim(login_id) <> ''
        AND char_length(login_id) <= 100
        AND login_id = lower(btrim(login_id))
    ),
    CONSTRAINT chk_platform_operators_password_hash CHECK (btrim(password_hash) <> ''),
    CONSTRAINT chk_platform_operators_name CHECK (btrim(name) <> '')
);

-- 공용 내부 token은 운영자 ID가 없을 수 있어 principal은 필수, 운영자 FK는 nullable로 유지한다.
ALTER TABLE bid_notice_base_amount_manual_collection_requests
    DROP CONSTRAINT fk_bn_base_amount_manual_requested_member;
ALTER TABLE bid_notice_base_amount_manual_collection_requests
    RENAME COLUMN requested_by_member_id TO requested_by_operator_id;
ALTER TABLE bid_notice_base_amount_manual_collection_requests
    ADD CONSTRAINT fk_bn_base_amount_manual_requested_operator
        FOREIGN KEY (requested_by_operator_id)
        REFERENCES platform_operators(id)
        ON DELETE RESTRICT;

ALTER TABLE bid_notice_purchase_item_manual_collection_requests
    DROP CONSTRAINT fk_bn_purchase_manual_member;
ALTER TABLE bid_notice_purchase_item_manual_collection_requests
    RENAME COLUMN requested_by_member_id TO requested_by_operator_id;
ALTER TABLE bid_notice_purchase_item_manual_collection_requests
    ADD CONSTRAINT fk_bn_purchase_manual_requested_operator
        FOREIGN KEY (requested_by_operator_id)
        REFERENCES platform_operators(id)
        ON DELETE RESTRICT;

-- 회사 안의 역할과 소속 종료 이력을 계정 수명주기와 독립적으로 보존한다.
CREATE TABLE company_memberships (
    id BIGSERIAL PRIMARY KEY,
    account_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    role VARCHAR(20) NOT NULL,
    job_title VARCHAR(30),
    department VARCHAR(30),
    status VARCHAR(20) NOT NULL,
    joined_at TIMESTAMPTZ NOT NULL,
    ended_at TIMESTAMPTZ,
    ended_by_account_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_company_memberships_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_memberships_company
        FOREIGN KEY (company_id) REFERENCES companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_company_memberships_ended_by_account
        FOREIGN KEY (ended_by_account_id) REFERENCES accounts(id) ON DELETE RESTRICT,
    CONSTRAINT chk_company_memberships_role
        CHECK (role IN ('ADMIN', 'AGENT', 'VIEWER')),
    CONSTRAINT chk_company_memberships_status
        CHECK (status IN ('ACTIVE', 'LEFT', 'REMOVED')),
    CONSTRAINT chk_company_memberships_lifecycle
        CHECK (
            (
                status = 'ACTIVE'
                AND ended_at IS NULL
                AND ended_by_account_id IS NULL
            )
            OR
            (
                status IN ('LEFT', 'REMOVED')
                AND ended_at IS NOT NULL
                AND ended_by_account_id IS NOT NULL
            )
        )
);

-- 한 계정은 종료 이력을 여러 건 가질 수 있지만 활성 소속은 최대 하나만 가진다.
CREATE UNIQUE INDEX uq_company_memberships_active_account
    ON company_memberships(account_id)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_company_memberships_company_status_role
    ON company_memberships(company_id, status, role, id);

CREATE INDEX idx_company_memberships_account_status
    ON company_memberships(account_id, status, id);
