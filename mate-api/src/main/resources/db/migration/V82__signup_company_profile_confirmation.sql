-- 가입 중 사업자번호로 확인한 나라장터 회사 기본정보를 회사 생성 전까지 connection에 보존한다.
CREATE TABLE account_business_connection_company_profiles (
    connection_id UUID PRIMARY KEY,
    lookup_status VARCHAR(30) NOT NULL,
    company_name VARCHAR(200),
    representative_name VARCHAR(100),
    base_address VARCHAR(500),
    detail_address VARCHAR(500),
    telephone_number VARCHAR(30),
    observed_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_account_business_connection_company_profile_connection
        FOREIGN KEY (connection_id) REFERENCES account_business_connections(id) ON DELETE RESTRICT,
    CONSTRAINT chk_account_business_connection_company_profile_status
        CHECK (lookup_status IN ('REGISTERED', 'NOT_REGISTERED')),
    CONSTRAINT chk_account_business_connection_company_profile_text
        CHECK (
            (company_name IS NULL OR char_length(company_name) BETWEEN 1 AND 200)
            AND (representative_name IS NULL OR char_length(representative_name) BETWEEN 1 AND 100)
            AND (base_address IS NULL OR char_length(base_address) BETWEEN 1 AND 500)
            AND (detail_address IS NULL OR char_length(detail_address) BETWEEN 1 AND 500)
            AND (telephone_number IS NULL OR char_length(telephone_number) BETWEEN 1 AND 30)
        ),
    CONSTRAINT chk_account_business_connection_company_profile_lookup_shape
        CHECK (
            lookup_status = 'REGISTERED'
            OR (
                company_name IS NULL
                AND representative_name IS NULL
                AND base_address IS NULL
                AND detail_address IS NULL
                AND telephone_number IS NULL
            )
        ),
    CONSTRAINT chk_account_business_connection_company_profile_timestamps
        CHECK (updated_at >= created_at AND observed_at <= updated_at)
);
