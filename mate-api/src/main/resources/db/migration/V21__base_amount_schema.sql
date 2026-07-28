-- 기초금액과 A 원문은 공통 처리 Job과 1:1로 연결하고, 원본 JSON을 수정하지 않은 채 보존한다.
CREATE TABLE bid_notice_base_amount_source_payloads (
    id BIGSERIAL PRIMARY KEY,
    processing_job_id BIGINT NOT NULL,
    collection_run_id BIGINT NOT NULL,
    collection_operation VARCHAR(50) NOT NULL,
    source_operation VARCHAR(50) NOT NULL,
    request_scope VARCHAR(30) NOT NULL,
    request_key VARCHAR(250) NOT NULL,
    request_params JSONB NOT NULL,
    target_bid_notice_id BIGINT,
    requested_bid_ntce_no VARCHAR(20),
    requested_bid_ntce_ord VARCHAR(10),
    item_count INTEGER NOT NULL DEFAULT 0,
    payload_json JSONB NOT NULL,
    fetched_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT uq_bn_base_amount_payload_job UNIQUE (processing_job_id),
    CONSTRAINT uq_bn_base_amount_payload_request_key UNIQUE (request_key),
    CONSTRAINT fk_bn_base_amount_payload_job
        FOREIGN KEY (processing_job_id)
        REFERENCES nara_source_payload_processing_jobs(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bn_base_amount_payload_run
        FOREIGN KEY (collection_run_id)
        REFERENCES nara_collection_runs(id),
    CONSTRAINT fk_bn_base_amount_payload_target_notice
        FOREIGN KEY (target_bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT chk_bn_base_amount_payload_collection_operation
        CHECK (collection_operation = 'BASE_AMOUNT'),
    CONSTRAINT chk_bn_base_amount_payload_source_operation
        CHECK (source_operation IN ('BASE_AMOUNT', 'A_VALUE')),
    CONSTRAINT chk_bn_base_amount_payload_request_scope
        CHECK (request_scope IN ('WINDOW', 'BID_NOTICE')),
    CONSTRAINT chk_bn_base_amount_payload_request_key_not_blank
        CHECK (btrim(request_key) <> ''),
    CONSTRAINT chk_bn_base_amount_payload_item_count_non_negative
        CHECK (item_count >= 0),
    CONSTRAINT chk_bn_base_amount_payload_scope_target
        CHECK (
            (
                request_scope = 'WINDOW'
                AND source_operation = 'BASE_AMOUNT'
                AND target_bid_notice_id IS NULL
                AND requested_bid_ntce_no IS NULL
                AND requested_bid_ntce_ord IS NULL
            )
            OR
            (
                request_scope = 'BID_NOTICE'
                AND target_bid_notice_id IS NOT NULL
                AND requested_bid_ntce_no IS NOT NULL
                AND btrim(requested_bid_ntce_no) <> ''
                AND requested_bid_ntce_ord IS NOT NULL
                AND btrim(requested_bid_ntce_ord) <> ''
            )
        )
);

-- 같은 실행에서 같은 API로 같은 공고를 다시 요청해도 활성 원문은 한 건만 유지한다.
CREATE UNIQUE INDEX uq_bn_base_amount_payload_run_source_target_active
    ON bid_notice_base_amount_source_payloads(collection_run_id, source_operation, target_bid_notice_id)
    WHERE request_scope = 'BID_NOTICE'
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_base_amount_payload_run
    ON bid_notice_base_amount_source_payloads(collection_run_id)
    WHERE deleted_at IS NULL;

CREATE INDEX idx_bn_base_amount_payload_target_notice
    ON bid_notice_base_amount_source_payloads(target_bid_notice_id)
    WHERE target_bid_notice_id IS NOT NULL
      AND deleted_at IS NULL;

-- 원문 항목 하나를 처리하지 못한 원인과 원본 항목을 보존한다.
CREATE TABLE bid_notice_base_amount_source_payload_failures (
    id BIGSERIAL PRIMARY KEY,
    source_payload_id BIGINT NOT NULL,
    item_index INTEGER NOT NULL,
    bid_ntce_no VARCHAR(20),
    bid_ntce_ord VARCHAR(10),
    target_bid_notice_id BIGINT,
    error_code VARCHAR(100) NOT NULL,
    error_field VARCHAR(100),
    error_message VARCHAR(1000) NOT NULL,
    raw_item_json JSONB NOT NULL,
    resolution_status VARCHAR(30) NOT NULL DEFAULT 'OPEN',
    resolved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bn_base_amount_failure_payload_item UNIQUE (source_payload_id, item_index),
    CONSTRAINT fk_bn_base_amount_failure_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bn_base_amount_failure_target_notice
        FOREIGN KEY (target_bid_notice_id)
        REFERENCES bid_notices(id),
    CONSTRAINT chk_bn_base_amount_failure_item_index_non_negative
        CHECK (item_index >= 0),
    CONSTRAINT chk_bn_base_amount_failure_resolution_status
        CHECK (resolution_status IN ('OPEN', 'RESOLVED')),
    CONSTRAINT chk_bn_base_amount_failure_resolution_time
        CHECK (
            (resolution_status = 'OPEN' AND resolved_at IS NULL)
            OR (resolution_status = 'RESOLVED' AND resolved_at IS NOT NULL)
        )
);

CREATE INDEX idx_bn_base_amount_failure_resolution
    ON bid_notice_base_amount_source_payload_failures(resolution_status, id);

-- 공고마다 현재 기초금액 공개 상태와 공식 값을 평생 한 행으로 관리한다.
-- 공고와 생명주기를 공유하므로 독립 soft-delete 컬럼을 두지 않는다.
CREATE TABLE bid_notice_base_amounts (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    publication_status VARCHAR(30) NOT NULL DEFAULT 'UNCHECKED',
    base_amount BIGINT,
    evaluation_base_amount BIGINT,
    pure_construction_cost BIGINT,
    available_amount BIGINT,
    base_amount_opened_at TIMESTAMPTZ,
    source_input_at TIMESTAMPTZ,
    reserve_price_range_begin_rate NUMERIC(12, 6),
    reserve_price_range_end_rate NUMERIC(12, 6),
    difficulty_coefficient NUMERIC(18, 8),
    other_general_expense_base_rate NUMERIC(12, 6),
    general_management_base_rate NUMERIC(12, 6),
    profit_base_rate NUMERIC(12, 6),
    labor_cost_base_rate NUMERIC(12, 6),
    environment_conservation_cost BIGINT,
    subcontract_payment_guarantee_fee BIGINT,
    remark1 VARCHAR(1000),
    remark2 VARCHAR(1000),
    bid_classification_no VARCHAR(20),
    last_checked_at TIMESTAMPTZ,
    next_check_at TIMESTAMPTZ,
    recheck_ended_at TIMESTAMPTZ,
    recheck_end_reason VARCHAR(1000),
    last_source_payload_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bid_notice_base_amount_notice UNIQUE (bid_notice_id),
    CONSTRAINT fk_bid_notice_base_amount_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bid_notice_base_amount_last_payload
        FOREIGN KEY (last_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bid_notice_base_amount_publication_status
        CHECK (publication_status IN ('UNCHECKED', 'PUBLISHED', 'RECHECK_EXHAUSTED')),
    CONSTRAINT chk_bid_notice_base_amount_non_negative
        CHECK (
            base_amount IS NULL OR base_amount >= 0
        ),
    CONSTRAINT chk_bid_notice_base_amount_evaluation_non_negative
        CHECK (
            evaluation_base_amount IS NULL OR evaluation_base_amount >= 0
        ),
    CONSTRAINT chk_bid_notice_base_amount_pure_cost_non_negative
        CHECK (
            pure_construction_cost IS NULL OR pure_construction_cost >= 0
        ),
    CONSTRAINT chk_bid_notice_base_amount_available_non_negative
        CHECK (
            available_amount IS NULL OR available_amount >= 0
        ),
    CONSTRAINT chk_bid_notice_base_amount_environment_cost_non_negative
        CHECK (
            environment_conservation_cost IS NULL OR environment_conservation_cost >= 0
        ),
    CONSTRAINT chk_bid_notice_base_amount_guarantee_fee_non_negative
        CHECK (
            subcontract_payment_guarantee_fee IS NULL OR subcontract_payment_guarantee_fee >= 0
        )
);

CREATE INDEX idx_bid_notice_base_amount_recheck
    ON bid_notice_base_amounts(next_check_at, id)
    WHERE publication_status = 'UNCHECKED'
      AND next_check_at IS NOT NULL;

-- 공고마다 A 적용 여부, 획득 상태와 향후 계산 상태를 평생 한 행으로 관리한다.
-- 기초금액 공개 전에는 독립 재확인 대상으로 잡지 않으므로 next_check_at은 NULL이다.
CREATE TABLE bid_notice_a_values (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    acquisition_status VARCHAR(40) NOT NULL DEFAULT 'WAITING_BASE_AMOUNT',
    is_applicable BOOLEAN,
    a_value_opened_at TIMESTAMPTZ,
    calculation_status VARCHAR(30) NOT NULL DEFAULT 'NOT_REQUESTED',
    calculated_amount BIGINT,
    calculation_rule_version VARCHAR(100),
    calculated_at TIMESTAMPTZ,
    last_base_amount_source_at TIMESTAMPTZ,
    last_base_amount_source_fingerprint VARCHAR(64),
    last_base_amount_source_payload_id BIGINT,
    last_a_value_fetched_at TIMESTAMPTZ,
    last_a_value_source_fingerprint VARCHAR(64),
    last_a_value_source_payload_id BIGINT,
    last_checked_at TIMESTAMPTZ,
    next_check_at TIMESTAMPTZ,
    recheck_ended_at TIMESTAMPTZ,
    recheck_end_reason VARCHAR(1000),
    last_source_payload_id BIGINT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bid_notice_a_value_notice UNIQUE (bid_notice_id),
    CONSTRAINT fk_bid_notice_a_value_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bid_notice_a_value_last_payload
        FOREIGN KEY (last_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bid_notice_a_value_last_base_payload
        FOREIGN KEY (last_base_amount_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bid_notice_a_value_last_a_payload
        FOREIGN KEY (last_a_value_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bid_notice_a_value_acquisition_status
        CHECK (
            acquisition_status IN (
                'WAITING_BASE_AMOUNT',
                'APPLICABILITY_UNKNOWN',
                'NOT_APPLICABLE',
                'PUBLISHED',
                'RECONCILIATION_REQUIRED',
                'RECHECK_EXHAUSTED'
            )
        ),
    CONSTRAINT chk_bid_notice_a_value_calculation_status
        CHECK (calculation_status IN ('NOT_REQUESTED', 'CALCULATED', 'CALCULATION_FAILED')),
    CONSTRAINT chk_bid_notice_a_value_applicability
        CHECK (
            (acquisition_status IN ('WAITING_BASE_AMOUNT', 'APPLICABILITY_UNKNOWN') AND is_applicable IS NULL)
            OR (acquisition_status = 'NOT_APPLICABLE' AND is_applicable = FALSE)
            OR (
                acquisition_status IN ('PUBLISHED', 'RECONCILIATION_REQUIRED')
                AND is_applicable = TRUE
            )
            OR acquisition_status = 'RECHECK_EXHAUSTED'
        ),
    CONSTRAINT chk_bid_notice_a_value_calculation
        CHECK (
            (
                calculation_status = 'NOT_REQUESTED'
                AND calculated_amount IS NULL
                AND calculation_rule_version IS NULL
                AND calculated_at IS NULL
            )
            OR
            (
                calculation_status = 'CALCULATED'
                AND calculated_amount IS NOT NULL
                AND calculated_amount >= 0
                AND calculation_rule_version IS NOT NULL
                AND calculated_at IS NOT NULL
            )
            OR
            (
                calculation_status = 'CALCULATION_FAILED'
                AND calculated_amount IS NULL
                AND calculated_at IS NOT NULL
            )
        )
);

CREATE INDEX idx_bid_notice_a_value_recheck
    ON bid_notice_a_values(next_check_at, id)
    WHERE acquisition_status IN ('APPLICABILITY_UNKNOWN', 'PUBLISHED', 'RECONCILIATION_REQUIRED')
      AND next_check_at IS NOT NULL;

-- A 구성항목의 의미는 API와 독립적인 component_code로 식별하고 적용 기간별 버전을 보존한다.
CREATE TABLE bid_notice_a_value_component_definitions (
    id BIGSERIAL PRIMARY KEY,
    component_code VARCHAR(100),
    source_amount_field VARCHAR(100) NOT NULL,
    component_name VARCHAR(200),
    review_status VARCHAR(30) NOT NULL,
    inclusion_mode VARCHAR(40),
    source_flag_field VARCHAR(100),
    effective_from TIMESTAMPTZ,
    effective_to TIMESTAMPTZ,
    official_source VARCHAR(500),
    official_version VARCHAR(100),
    first_seen_at TIMESTAMPTZ,
    first_detected_source_operation VARCHAR(50),
    first_detected_source_payload_id BIGINT,
    first_detected_item_index INTEGER,
    approved_by VARCHAR(100),
    approved_at TIMESTAMPTZ,
    rejected_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_a_component_definition_first_payload
        FOREIGN KEY (first_detected_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_a_component_definition_source_field_not_blank
        CHECK (btrim(source_amount_field) <> ''),
    CONSTRAINT chk_a_component_definition_review_status
        CHECK (review_status IN ('APPROVED', 'NEEDS_REVIEW', 'REJECTED')),
    CONSTRAINT chk_a_component_definition_inclusion_mode
        CHECK (
            inclusion_mode IS NULL
            OR inclusion_mode IN ('ALWAYS_WHEN_A_APPLIES', 'SOURCE_FLAG')
        ),
    CONSTRAINT chk_a_component_definition_source_operation
        CHECK (
            first_detected_source_operation IS NULL
            OR first_detected_source_operation IN ('BASE_AMOUNT', 'A_VALUE')
        ),
    CONSTRAINT chk_a_component_definition_first_item_non_negative
        CHECK (first_detected_item_index IS NULL OR first_detected_item_index >= 0),
    CONSTRAINT chk_a_component_definition_effective_range
        CHECK (effective_to IS NULL OR effective_from IS NULL OR effective_from < effective_to),
    CONSTRAINT chk_a_component_definition_review_fields
        CHECK (
            (
                review_status = 'APPROVED'
                AND component_code IS NOT NULL
                AND btrim(component_code) <> ''
                AND component_name IS NOT NULL
                AND btrim(component_name) <> ''
                AND inclusion_mode IS NOT NULL
                AND approved_at IS NOT NULL
                AND rejected_at IS NULL
            )
            OR
            (
                review_status = 'NEEDS_REVIEW'
                AND component_code IS NULL
                AND inclusion_mode IS NULL
                AND approved_at IS NULL
                AND rejected_at IS NULL
            )
            OR
            (
                review_status = 'REJECTED'
                AND approved_at IS NULL
                AND rejected_at IS NOT NULL
            )
        ),
    CONSTRAINT chk_a_component_definition_flag_mode
        CHECK (
            (inclusion_mode = 'SOURCE_FLAG' AND source_flag_field IS NOT NULL AND btrim(source_flag_field) <> '')
            OR (inclusion_mode IS DISTINCT FROM 'SOURCE_FLAG' AND source_flag_field IS NULL)
        ),
    CONSTRAINT chk_a_component_definition_first_detection
        CHECK (
            (
                first_detected_source_operation IS NULL
                AND first_detected_source_payload_id IS NULL
                AND first_detected_item_index IS NULL
            )
            OR
            (
                first_detected_source_operation IS NOT NULL
                AND first_detected_source_payload_id IS NOT NULL
                AND first_detected_item_index IS NOT NULL
                AND first_seen_at IS NOT NULL
            )
        )
);

-- 미승인 후보는 component_code가 NULL이므로 공식 코드 unique 대상에서 제외한다.
CREATE UNIQUE INDEX uq_a_component_definition_code_version
    ON bid_notice_a_value_component_definitions(component_code, effective_from)
    NULLS NOT DISTINCT
    WHERE component_code IS NOT NULL;

-- 같은 응답 필드를 두 API에서 발견해도 적용 시작 시각별 정의 후보는 한 건만 만든다.
CREATE UNIQUE INDEX uq_a_component_definition_field_version
    ON bid_notice_a_value_component_definitions(source_amount_field, effective_from)
    NULLS NOT DISTINCT;

-- 승인된 정의가 특정 공고에 적용된 금액과 포함 여부를 저장한다.
CREATE TABLE bid_notice_a_value_components (
    id BIGSERIAL PRIMARY KEY,
    a_value_id BIGINT NOT NULL,
    component_definition_id BIGINT NOT NULL,
    amount BIGINT,
    included BOOLEAN NOT NULL,
    source_flag_value VARCHAR(30),
    source_payload_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_bid_notice_a_value_component UNIQUE (a_value_id, component_definition_id),
    CONSTRAINT fk_bid_notice_a_value_component_a_value
        FOREIGN KEY (a_value_id)
        REFERENCES bid_notice_a_values(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bid_notice_a_value_component_definition
        FOREIGN KEY (component_definition_id)
        REFERENCES bid_notice_a_value_component_definitions(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_bid_notice_a_value_component_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bid_notice_a_value_component_amount_non_negative
        CHECK (amount IS NULL OR amount >= 0),
    CONSTRAINT chk_bid_notice_a_value_component_included_amount
        CHECK (included = FALSE OR amount IS NOT NULL)
);

-- 새로 승인한 정의를 원문에 제한된 batch로 다시 적용하기 위한 실행 장부다.
CREATE TABLE bid_notice_a_value_component_reprocess_requests (
    id BIGSERIAL PRIMARY KEY,
    component_definition_id BIGINT NOT NULL,
    reprocess_from_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    last_source_payload_id BIGINT,
    processed_payload_count INTEGER NOT NULL DEFAULT 0,
    succeeded_item_count INTEGER NOT NULL DEFAULT 0,
    failed_item_count INTEGER NOT NULL DEFAULT 0,
    error_message VARCHAR(1000),
    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_a_component_reprocess_definition
        FOREIGN KEY (component_definition_id)
        REFERENCES bid_notice_a_value_component_definitions(id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_a_component_reprocess_last_payload
        FOREIGN KEY (last_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_a_component_reprocess_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'FAILED')),
    CONSTRAINT chk_a_component_reprocess_processed_non_negative
        CHECK (processed_payload_count >= 0),
    CONSTRAINT chk_a_component_reprocess_succeeded_non_negative
        CHECK (succeeded_item_count >= 0),
    CONSTRAINT chk_a_component_reprocess_failed_non_negative
        CHECK (failed_item_count >= 0)
);

CREATE INDEX idx_a_component_reprocess_status
    ON bid_notice_a_value_component_reprocess_requests(status, id);

-- 공식 seed는 API 처리 중 발견한 후보가 아니므로 최초 발견 정보는 NULL로 둔다.
INSERT INTO bid_notice_a_value_component_definitions (
    component_code,
    source_amount_field,
    component_name,
    review_status,
    inclusion_mode,
    source_flag_field,
    effective_from,
    official_source,
    approved_by,
    approved_at
)
VALUES
    ('NATIONAL_PENSION', 'npnInsrprm', '국민연금보험료', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('HEALTH_INSURANCE', 'mrfnHealthInsrprm', '국민건강보험료', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('LONG_TERM_CARE_INSURANCE', 'odsnLngtrmrcprInsrprm', '노인장기요양보험료', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('RETIREMENT_MUTUAL_AID', 'rtrfundNon', '퇴직공제부금비', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('OCCUPATIONAL_SAFETY_HEALTH', 'sftyMngcst', '산업안전보건관리비', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('SAFETY_MANAGEMENT', 'sftyChckMngcst', '안전관리비', 'APPROVED', 'ALWAYS_WHEN_A_APPLIES', NULL, NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('QUALITY_MANAGEMENT', 'qltyMngcst', '품질관리비', 'APPROVED', 'SOURCE_FLAG', 'qltyMngcstAObjYn', NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP),
    ('STANDARD_MARKET_UNIT_PRICE', 'smkpAmt', '표준시장단가금액', 'APPROVED', 'SOURCE_FLAG', 'smkpAmtYn', NULL, '조달청 공식 명세', 'SYSTEM_SEED', CURRENT_TIMESTAMP);

-- seed 누락을 조용히 허용하지 않고 공식 구성항목 수와 필드 중복 방지 계약을 검증한다.
DO $$
DECLARE
    official_definition_count INTEGER;
BEGIN
    SELECT COUNT(*)
    INTO official_definition_count
    FROM bid_notice_a_value_component_definitions
    WHERE review_status = 'APPROVED'
      AND official_source = '조달청 공식 명세';

    IF official_definition_count <> 8 THEN
        RAISE EXCEPTION
            '공식 A 구성항목 seed 건수가 일치하지 않습니다. expected=8, actual=%',
            official_definition_count;
    END IF;
END
$$;

-- 기존 활성 공고는 최초 저장 시각부터 기초금액 재확인 대상이며, A는 기초금액 공개 전까지 대기한다.
INSERT INTO bid_notice_base_amounts (
    bid_notice_id,
    publication_status,
    last_checked_at,
    next_check_at,
    created_at,
    updated_at
)
SELECT
    id,
    'UNCHECKED',
    NULL,
    created_at,
    created_at,
    created_at
FROM bid_notices
WHERE deleted_at IS NULL
ON CONFLICT (bid_notice_id) DO NOTHING;

INSERT INTO bid_notice_a_values (
    bid_notice_id,
    acquisition_status,
    calculation_status,
    last_checked_at,
    next_check_at,
    created_at,
    updated_at
)
SELECT
    id,
    'WAITING_BASE_AMOUNT',
    'NOT_REQUESTED',
    NULL,
    NULL,
    created_at,
    created_at
FROM bid_notices
WHERE deleted_at IS NULL
ON CONFLICT (bid_notice_id) DO NOTHING;
