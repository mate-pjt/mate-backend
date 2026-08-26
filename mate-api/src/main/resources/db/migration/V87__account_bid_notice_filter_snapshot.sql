-- 사용자가 수정하거나 초기화한 공고 필터를 계정마다 한 행으로 보존한다.
-- 저장값이 없을 때만 회사 기본값을 사용하므로, 빈 배열도 사용자가 확정한 선택으로 남긴다.
CREATE TABLE account_bid_notice_filters (
    -- 한 계정에 개인 필터가 두 개 생기지 않게 한다.
    account_id BIGINT PRIMARY KEY,
    version BIGINT NOT NULL,
    bid_types VARCHAR(20)[] NOT NULL DEFAULT '{}',
    region_codes VARCHAR(20)[] NOT NULL DEFAULT '{}',
    industry_codes VARCHAR(20)[] NOT NULL DEFAULT '{}',
    contract_methods VARCHAR(30)[] NOT NULL DEFAULT '{}',
    date_type VARCHAR(30),
    date_from DATE,
    date_to DATE,
    amount_type VARCHAR(30),
    amount_min BIGINT,
    amount_max BIGINT,
    region_only BOOLEAN NOT NULL DEFAULT FALSE,
    joint_contract VARCHAR(20) NOT NULL DEFAULT 'ALL',
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- 계정 삭제와 함께 더는 사용할 수 없는 개인 필터도 제거한다.
    CONSTRAINT fk_account_bid_notice_filters_account
        FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE,
    -- 화면이 본 버전과 현재 버전을 비교해 다른 화면의 최신 변경을 덮어쓰지 않게 한다.
    CONSTRAINT chk_account_bid_notice_filters_version CHECK (version > 0),
    -- API가 허용한 선택값과 개수·범위 조합만 DB에도 저장되게 한다.
    CONSTRAINT chk_account_bid_notice_filters_bid_types CHECK (
        bid_types <@ ARRAY['CONSTRUCTION', 'SERVICE', 'GOODS']::VARCHAR[]
        AND cardinality(bid_types) <= 3
    ),
    CONSTRAINT chk_account_bid_notice_filters_contract_methods CHECK (
        contract_methods <@ ARRAY['GENERAL', 'LIMITED', 'NOMINATION', 'PRIVATE']::VARCHAR[]
        AND cardinality(contract_methods) <= 4
    ),
    CONSTRAINT chk_account_bid_notice_filters_region_codes CHECK (cardinality(region_codes) <= 50),
    CONSTRAINT chk_account_bid_notice_filters_industry_codes CHECK (cardinality(industry_codes) <= 100),
    CONSTRAINT chk_account_bid_notice_filters_date_type CHECK (
        date_type IS NULL OR date_type IN ('BID_BEGIN', 'PARTICIPATION_DEADLINE', 'BID_CLOSE')
    ),
    CONSTRAINT chk_account_bid_notice_filters_date_range CHECK (
        (date_from IS NULL AND date_to IS NULL OR date_type IS NOT NULL)
        AND (date_from IS NULL OR date_to IS NULL OR date_from <= date_to)
    ),
    CONSTRAINT chk_account_bid_notice_filters_amount_type CHECK (
        amount_type IS NULL OR amount_type IN ('BASE_PRICE', 'ESTIMATED_PRICE')
    ),
    CONSTRAINT chk_account_bid_notice_filters_amount_range CHECK (
        amount_min IS NULL OR amount_min >= 0
    ),
    CONSTRAINT chk_account_bid_notice_filters_amount_max CHECK (
        amount_max IS NULL OR amount_max >= 0
    ),
    CONSTRAINT chk_account_bid_notice_filters_amount_shape CHECK (
        (amount_min IS NULL AND amount_max IS NULL OR amount_type IS NOT NULL)
        AND (amount_min IS NULL OR amount_max IS NULL OR amount_min <= amount_max)
    ),
    CONSTRAINT chk_account_bid_notice_filters_region_only CHECK (
        region_only = FALSE OR cardinality(region_codes) > 0
    ),
    CONSTRAINT chk_account_bid_notice_filters_joint_contract CHECK (
        joint_contract IN ('ALL', 'REQUIRED', 'AVAILABLE')
    )
);
