-- UI-ADOAAA-010R 업로드 한 건의 처리 상태와 안전한 metadata만 보존한다.
-- 원본 file bytes, 전체 원문 row, 국내실적금액은 저장하지 않는다.
CREATE TABLE procurement_company_report_snapshots (
    id UUID PRIMARY KEY,
    source VARCHAR(40) NOT NULL,
    report_name VARCHAR(200) NOT NULL,
    snapshot_date DATE NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    content_sha256 CHAR(64) NOT NULL,
    status VARCHAR(30) NOT NULL,
    total_row_count INTEGER NOT NULL DEFAULT 0,
    success_row_count INTEGER NOT NULL DEFAULT 0,
    failure_row_count INTEGER NOT NULL DEFAULT 0,
    duplicate_row_count INTEGER NOT NULL DEFAULT 0,
    company_count INTEGER NOT NULL DEFAULT 0,
    failure_code VARCHAR(60),
    failure_message VARCHAR(300),
    uploaded_at TIMESTAMPTZ NOT NULL,
    processing_started_at TIMESTAMPTZ,
    processed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_procurement_company_report_snapshot_fingerprint
        UNIQUE (report_name, snapshot_date, content_sha256),
    CONSTRAINT chk_procurement_company_report_snapshot_source
        CHECK (source = 'G2B_REPORT'),
    CONSTRAINT chk_procurement_company_report_snapshot_text
        CHECK (
            char_length(source) BETWEEN 1 AND 40
            AND char_length(report_name) BETWEEN 1 AND 200
            AND char_length(original_filename) BETWEEN 1 AND 255
            AND content_sha256 ~ '^[0-9a-f]{64}$'
            AND (failure_code IS NULL OR char_length(failure_code) BETWEEN 1 AND 60)
            AND (failure_message IS NULL OR char_length(failure_message) BETWEEN 1 AND 300)
        ),
    CONSTRAINT chk_procurement_company_report_snapshot_status
        CHECK (status IN ('RECEIVED', 'PROCESSING', 'PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')),
    CONSTRAINT chk_procurement_company_report_snapshot_counts
        CHECK (
            total_row_count >= 0
            AND success_row_count >= 0
            AND failure_row_count >= 0
            AND duplicate_row_count >= 0
            AND company_count >= 0
            AND success_row_count + failure_row_count + duplicate_row_count <= total_row_count
        ),
    CONSTRAINT chk_procurement_company_report_snapshot_timestamps
        CHECK (
            updated_at >= created_at
            AND uploaded_at >= created_at
            AND (processing_started_at IS NULL OR processing_started_at >= uploaded_at)
            AND (processed_at IS NULL OR processed_at >= COALESCE(processing_started_at, uploaded_at))
        ),
    CONSTRAINT chk_procurement_company_report_snapshot_lifecycle
        CHECK (
            (
                status = 'RECEIVED'
                AND processing_started_at IS NULL
                AND processed_at IS NULL
                AND total_row_count = 0
                AND success_row_count = 0
                AND failure_row_count = 0
                AND duplicate_row_count = 0
                AND company_count = 0
                AND failure_code IS NULL
                AND failure_message IS NULL
            )
            OR
            (
                status = 'PROCESSING'
                AND processing_started_at IS NOT NULL
                AND processed_at IS NULL
                AND failure_code IS NULL
                AND failure_message IS NULL
            )
            OR
            (
                status = 'PROCESSED'
                AND processing_started_at IS NOT NULL
                AND processed_at IS NOT NULL
                AND success_row_count > 0
                AND failure_row_count = 0
                AND success_row_count + duplicate_row_count = total_row_count
                AND company_count > 0
                AND failure_code IS NULL
                AND failure_message IS NULL
            )
            OR
            (
                status = 'PARTIALLY_PROCESSED'
                AND processing_started_at IS NOT NULL
                AND processed_at IS NOT NULL
                AND success_row_count > 0
                AND failure_row_count > 0
                AND success_row_count + failure_row_count + duplicate_row_count = total_row_count
                AND company_count > 0
                AND failure_code IS NULL
                AND failure_message IS NULL
            )
            OR
            (
                status = 'FAILED'
                AND processing_started_at IS NOT NULL
                AND processed_at IS NOT NULL
                AND failure_code IS NOT NULL
                AND failure_message IS NOT NULL
            )
        )
);

-- authoritative snapshot은 PROCESSED 상태만 조회한다. partial/failed row는 감사 근거로만 남는다.
CREATE INDEX idx_procurement_company_report_snapshots_authoritative
    ON procurement_company_report_snapshots(report_name, snapshot_date DESC, processed_at DESC)
    WHERE status = 'PROCESSED';

-- 하나의 semantic upload request를 여러 Idempotency-Key와 안전하게 연결하는 ledger다.
CREATE TABLE procurement_company_report_upload_requests (
    idempotency_key UUID PRIMARY KEY,
    snapshot_id UUID NOT NULL,
    report_name VARCHAR(200) NOT NULL,
    snapshot_date DATE NOT NULL,
    content_sha256 CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_procurement_company_report_upload_request_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT chk_procurement_company_report_upload_request_text
        CHECK (
            char_length(report_name) BETWEEN 1 AND 200
            AND content_sha256 ~ '^[0-9a-f]{64}$'
        )
);

CREATE INDEX idx_procurement_company_report_upload_requests_snapshot
    ON procurement_company_report_upload_requests(snapshot_id);

-- snapshot 안의 회사 identifier와 보고서 raw metadata를 한 번만 보존한다.
CREATE TABLE procurement_company_report_companies (
    id BIGSERIAL PRIMARY KEY,
    snapshot_id UUID NOT NULL,
    business_number CHAR(10) NOT NULL,
    raw_company_name VARCHAR(300),
    raw_company_type VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_procurement_company_report_company_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT uq_procurement_company_report_company_business_number
        UNIQUE (snapshot_id, business_number),
    CONSTRAINT chk_procurement_company_report_company_business_number
        CHECK (business_number ~ '^[0-9]{10}$'),
    CONSTRAINT chk_procurement_company_report_company_raw_text
        CHECK (
            (raw_company_name IS NULL OR char_length(raw_company_name) BETWEEN 1 AND 300)
            AND (raw_company_type IS NULL OR char_length(raw_company_type) BETWEEN 1 AND 100)
        )
);

-- 회사별 raw source 업종의 시공능력평가액 관측이다. 국내실적금액은 포함하지 않는다.
CREATE TABLE procurement_company_capability_observations (
    id BIGSERIAL PRIMARY KEY,
    report_company_id BIGINT NOT NULL,
    source_row_number INTEGER NOT NULL,
    row_fingerprint CHAR(64) NOT NULL,
    raw_industry_name VARCHAR(300) NOT NULL,
    normalized_source_name VARCHAR(300) NOT NULL,
    raw_amount_text VARCHAR(100),
    amount_krw NUMERIC(20, 0),
    raw_representative_license VARCHAR(20),
    representative_license BOOLEAN,
    mapping_status VARCHAR(30) NOT NULL,
    target_industry_id BIGINT,
    industry_reference_mapping_id BIGINT,
    resolved_display_subcategory_name VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_procurement_company_capability_report_company
        FOREIGN KEY (report_company_id) REFERENCES procurement_company_report_companies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_procurement_company_capability_target_industry
        FOREIGN KEY (target_industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT fk_procurement_company_capability_reference_mapping
        FOREIGN KEY (industry_reference_mapping_id) REFERENCES industry_reference_mappings(id) ON DELETE RESTRICT,
    CONSTRAINT uq_procurement_company_capability_source_industry
        UNIQUE (report_company_id, normalized_source_name),
    CONSTRAINT chk_procurement_company_capability_row
        CHECK (source_row_number > 0),
    CONSTRAINT chk_procurement_company_capability_raw_text
        CHECK (
            char_length(raw_industry_name) BETWEEN 1 AND 300
            AND char_length(normalized_source_name) BETWEEN 1 AND 300
            AND row_fingerprint ~ '^[0-9a-f]{64}$'
            AND (raw_amount_text IS NULL OR char_length(raw_amount_text) BETWEEN 0 AND 100)
            AND (raw_representative_license IS NULL OR char_length(raw_representative_license) BETWEEN 0 AND 20)
            AND (
                resolved_display_subcategory_name IS NULL
                OR char_length(resolved_display_subcategory_name) BETWEEN 1 AND 200
            )
        ),
    CONSTRAINT chk_procurement_company_capability_amount
        CHECK (amount_krw IS NULL OR amount_krw >= 0),
    CONSTRAINT chk_procurement_company_capability_mapping_status
        CHECK (
            mapping_status IN (
                'CURRENT_CODE', 'CURRENT_NAME', 'OFFICIAL_ALIAS', 'OFFICIAL_SUCCESSOR', 'AMBIGUOUS', 'UNMAPPED'
            )
        ),
    CONSTRAINT chk_procurement_company_capability_mapping_shape
        CHECK (
            (
                mapping_status IN ('CURRENT_CODE', 'CURRENT_NAME')
                AND target_industry_id IS NOT NULL
                AND industry_reference_mapping_id IS NULL
                AND resolved_display_subcategory_name IS NULL
            )
            OR
            (
                mapping_status IN ('OFFICIAL_ALIAS', 'OFFICIAL_SUCCESSOR')
                AND target_industry_id IS NOT NULL
                AND industry_reference_mapping_id IS NOT NULL
            )
            OR
            (
                mapping_status IN ('AMBIGUOUS', 'UNMAPPED')
                AND target_industry_id IS NULL
                AND industry_reference_mapping_id IS NULL
                AND resolved_display_subcategory_name IS NULL
            )
        )
);

-- 세 기업 인증의 raw text와 YES/NO/UNKNOWN 관측을 회사당 한 건씩 보존한다.
CREATE TABLE procurement_company_certification_observations (
    id BIGSERIAL PRIMARY KEY,
    report_company_id BIGINT NOT NULL,
    source_row_number INTEGER NOT NULL,
    certification_type VARCHAR(30) NOT NULL,
    raw_value VARCHAR(20) NOT NULL,
    normalized_status VARCHAR(10) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_procurement_company_certification_report_company
        FOREIGN KEY (report_company_id) REFERENCES procurement_company_report_companies(id) ON DELETE RESTRICT,
    CONSTRAINT uq_procurement_company_certification_type
        UNIQUE (report_company_id, certification_type),
    CONSTRAINT chk_procurement_company_certification_row
        CHECK (source_row_number > 0),
    CONSTRAINT chk_procurement_company_certification_type
        CHECK (certification_type IN ('WOMEN_OWNED', 'DISABLED_OWNED', 'SOCIAL_ENTERPRISE')),
    CONSTRAINT chk_procurement_company_certification_status
        CHECK (normalized_status IN ('YES', 'NO', 'UNKNOWN')),
    CONSTRAINT chk_procurement_company_certification_raw_text
        CHECK (char_length(raw_value) BETWEEN 0 AND 20)
);

-- 복구 가능한 row/field 오류만 bounded evidence로 남기며 전체 원문 row와 식별자 원문은 저장하지 않는다.
CREATE TABLE procurement_company_report_failures (
    id BIGSERIAL PRIMARY KEY,
    snapshot_id UUID NOT NULL,
    source_row_number INTEGER NOT NULL,
    error_code VARCHAR(60) NOT NULL,
    field_name VARCHAR(100),
    failure_message VARCHAR(300) NOT NULL,
    evidence_digest_prefix CHAR(12),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_procurement_company_report_failure_snapshot
        FOREIGN KEY (snapshot_id) REFERENCES procurement_company_report_snapshots(id) ON DELETE RESTRICT,
    CONSTRAINT chk_procurement_company_report_failure_row
        CHECK (source_row_number > 0),
    CONSTRAINT chk_procurement_company_report_failure_text
        CHECK (
            char_length(error_code) BETWEEN 1 AND 60
            AND (field_name IS NULL OR char_length(field_name) BETWEEN 1 AND 100)
            AND char_length(failure_message) BETWEEN 1 AND 300
            AND (evidence_digest_prefix IS NULL OR evidence_digest_prefix ~ '^[0-9a-f]{12}$')
        )
);

CREATE INDEX idx_procurement_company_report_failures_snapshot_row
    ON procurement_company_report_failures(snapshot_id, source_row_number, id);
