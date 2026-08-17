-- MAT-110 separates the notice-level collection lifecycle from the current official value.
-- Existing published construction values are migrated to the NOTICE identity without inference.

ALTER TABLE bid_notice_base_amounts
    RENAME TO bid_notice_base_amount_collection_states;

ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT uq_bid_notice_base_amount_notice
        TO uq_bn_base_amount_collection_state_notice;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT fk_bid_notice_base_amount_notice
        TO fk_bn_base_amount_collection_state_notice;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT fk_bid_notice_base_amount_last_payload
        TO fk_bn_base_amount_collection_state_last_payload;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_publication_status
        TO chk_bn_base_amount_collection_state_publication_status;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_non_negative
        TO chk_bn_base_amount_collection_state_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_evaluation_non_negative
        TO chk_bn_base_amount_collection_state_evaluation_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_pure_cost_non_negative
        TO chk_bn_base_amount_collection_state_pure_cost_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_available_non_negative
        TO chk_bn_base_amount_collection_state_available_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_environment_cost_non_negative
        TO chk_bn_base_amount_state_environment_cost_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_guarantee_fee_non_negative
        TO chk_bn_base_amount_state_guarantee_fee_non_negative;
ALTER TABLE bid_notice_base_amount_collection_states
    RENAME CONSTRAINT chk_bid_notice_base_amount_publication_payload
        TO chk_bn_base_amount_collection_state_publication_payload;
ALTER INDEX idx_bid_notice_base_amount_recheck
    RENAME TO idx_bn_base_amount_collection_state_recheck;

CREATE TABLE bid_notice_base_amounts (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    scope VARCHAR(30) NOT NULL,
    bid_classification_no VARCHAR(20),
    base_amount BIGINT NOT NULL,
    evaluation_base_amount BIGINT,
    pure_construction_cost BIGINT,
    available_amount BIGINT,
    base_amount_opened_at TIMESTAMPTZ,
    source_input_at TIMESTAMPTZ NOT NULL,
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
    source_payload_id BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted_at TIMESTAMPTZ,
    CONSTRAINT fk_bn_base_amount_notice
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notices(id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bn_base_amount_source_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bn_base_amount_scope
        CHECK (scope IN ('NOTICE', 'CLASSIFICATION')),
    CONSTRAINT chk_bn_base_amount_identity
        CHECK (
            (scope = 'NOTICE' AND bid_classification_no IS NULL)
            OR
            (
                scope = 'CLASSIFICATION'
                AND bid_classification_no ~ '^[1-9][0-9]*$'
            )
        ),
    CONSTRAINT chk_bn_base_amount_non_negative
        CHECK (base_amount >= 0),
    CONSTRAINT chk_bn_base_amount_evaluation_non_negative
        CHECK (evaluation_base_amount IS NULL OR evaluation_base_amount >= 0),
    CONSTRAINT chk_bn_base_amount_pure_cost_non_negative
        CHECK (pure_construction_cost IS NULL OR pure_construction_cost >= 0),
    CONSTRAINT chk_bn_base_amount_available_non_negative
        CHECK (available_amount IS NULL OR available_amount >= 0),
    CONSTRAINT chk_bn_base_amount_environment_cost_non_negative
        CHECK (environment_conservation_cost IS NULL OR environment_conservation_cost >= 0),
    CONSTRAINT chk_bn_base_amount_guarantee_fee_non_negative
        CHECK (subcontract_payment_guarantee_fee IS NULL OR subcontract_payment_guarantee_fee >= 0)
);

CREATE UNIQUE INDEX uq_bn_base_amount_notice_active
    ON bid_notice_base_amounts(bid_notice_id)
    WHERE scope = 'NOTICE'
      AND deleted_at IS NULL;

CREATE UNIQUE INDEX uq_bn_base_amount_classification_active
    ON bid_notice_base_amounts(bid_notice_id, bid_classification_no)
    WHERE scope = 'CLASSIFICATION'
      AND deleted_at IS NULL;

CREATE INDEX idx_bn_base_amount_notice_lookup
    ON bid_notice_base_amounts(bid_notice_id, scope)
    WHERE deleted_at IS NULL;

DO
$$
DECLARE
    invalid_published_count BIGINT;
    residual_unpublished_value_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_published_count
    FROM bid_notice_base_amount_collection_states
    WHERE publication_status = 'PUBLISHED'
      AND (
          base_amount IS NULL
          OR source_input_at IS NULL
          OR last_source_payload_id IS NULL
      );

    IF invalid_published_count > 0 THEN
        RAISE EXCEPTION
            '공개 기초금액의 필수 값 또는 출처가 없습니다. count=%',
            invalid_published_count;
    END IF;

    SELECT COUNT(*)
    INTO residual_unpublished_value_count
    FROM bid_notice_base_amount_collection_states
    WHERE publication_status <> 'PUBLISHED'
      AND (
          base_amount IS NOT NULL
          OR evaluation_base_amount IS NOT NULL
          OR pure_construction_cost IS NOT NULL
          OR available_amount IS NOT NULL
          OR base_amount_opened_at IS NOT NULL
          OR source_input_at IS NOT NULL
          OR reserve_price_range_begin_rate IS NOT NULL
          OR reserve_price_range_end_rate IS NOT NULL
          OR difficulty_coefficient IS NOT NULL
          OR other_general_expense_base_rate IS NOT NULL
          OR general_management_base_rate IS NOT NULL
          OR profit_base_rate IS NOT NULL
          OR labor_cost_base_rate IS NOT NULL
          OR environment_conservation_cost IS NOT NULL
          OR subcontract_payment_guarantee_fee IS NOT NULL
          OR remark1 IS NOT NULL
          OR remark2 IS NOT NULL
          OR bid_classification_no IS NOT NULL
          OR last_source_payload_id IS NOT NULL
      );

    IF residual_unpublished_value_count > 0 THEN
        RAISE EXCEPTION
            '미공개 collection state에 공식 값이 남아 있습니다. count=%',
            residual_unpublished_value_count;
    END IF;
END
$$;

INSERT INTO bid_notice_base_amounts (
    bid_notice_id,
    scope,
    bid_classification_no,
    base_amount,
    evaluation_base_amount,
    pure_construction_cost,
    available_amount,
    base_amount_opened_at,
    source_input_at,
    reserve_price_range_begin_rate,
    reserve_price_range_end_rate,
    difficulty_coefficient,
    other_general_expense_base_rate,
    general_management_base_rate,
    profit_base_rate,
    labor_cost_base_rate,
    environment_conservation_cost,
    subcontract_payment_guarantee_fee,
    remark1,
    remark2,
    source_payload_id,
    created_at,
    updated_at
)
SELECT
    bid_notice_id,
    'NOTICE',
    NULL,
    base_amount,
    evaluation_base_amount,
    pure_construction_cost,
    available_amount,
    base_amount_opened_at,
    source_input_at,
    reserve_price_range_begin_rate,
    reserve_price_range_end_rate,
    difficulty_coefficient,
    other_general_expense_base_rate,
    general_management_base_rate,
    profit_base_rate,
    labor_cost_base_rate,
    environment_conservation_cost,
    subcontract_payment_guarantee_fee,
    remark1,
    remark2,
    last_source_payload_id,
    created_at,
    updated_at
FROM bid_notice_base_amount_collection_states
WHERE publication_status = 'PUBLISHED';

DO
$$
DECLARE
    published_count BIGINT;
    notice_value_count BIGINT;
    value_mismatch_count BIGINT;
    duplicate_state_count BIGINT;
    duplicate_notice_value_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO published_count
    FROM bid_notice_base_amount_collection_states
    WHERE publication_status = 'PUBLISHED';

    SELECT COUNT(*)
    INTO notice_value_count
    FROM bid_notice_base_amounts
    WHERE scope = 'NOTICE'
      AND deleted_at IS NULL;

    IF published_count <> notice_value_count THEN
        RAISE EXCEPTION
            '공개 상태와 NOTICE 공식 값 수가 일치하지 않습니다. state=%, value=%',
            published_count,
            notice_value_count;
    END IF;

    SELECT COUNT(*)
    INTO value_mismatch_count
    FROM bid_notice_base_amount_collection_states state
    JOIN bid_notice_base_amounts value
      ON value.bid_notice_id = state.bid_notice_id
     AND value.scope = 'NOTICE'
     AND value.deleted_at IS NULL
    WHERE state.publication_status = 'PUBLISHED'
      AND (
          value.base_amount IS DISTINCT FROM state.base_amount
          OR value.evaluation_base_amount IS DISTINCT FROM state.evaluation_base_amount
          OR value.pure_construction_cost IS DISTINCT FROM state.pure_construction_cost
          OR value.available_amount IS DISTINCT FROM state.available_amount
          OR value.base_amount_opened_at IS DISTINCT FROM state.base_amount_opened_at
          OR value.source_input_at IS DISTINCT FROM state.source_input_at
          OR value.reserve_price_range_begin_rate IS DISTINCT FROM state.reserve_price_range_begin_rate
          OR value.reserve_price_range_end_rate IS DISTINCT FROM state.reserve_price_range_end_rate
          OR value.difficulty_coefficient IS DISTINCT FROM state.difficulty_coefficient
          OR value.other_general_expense_base_rate IS DISTINCT FROM state.other_general_expense_base_rate
          OR value.general_management_base_rate IS DISTINCT FROM state.general_management_base_rate
          OR value.profit_base_rate IS DISTINCT FROM state.profit_base_rate
          OR value.labor_cost_base_rate IS DISTINCT FROM state.labor_cost_base_rate
          OR value.environment_conservation_cost IS DISTINCT FROM state.environment_conservation_cost
          OR value.subcontract_payment_guarantee_fee IS DISTINCT FROM state.subcontract_payment_guarantee_fee
          OR value.remark1 IS DISTINCT FROM state.remark1
          OR value.remark2 IS DISTINCT FROM state.remark2
          OR value.source_payload_id IS DISTINCT FROM state.last_source_payload_id
      );

    IF value_mismatch_count > 0 THEN
        RAISE EXCEPTION
            'NOTICE 공식 값 또는 원천 연결이 기존 공개 상태와 일치하지 않습니다. count=%',
            value_mismatch_count;
    END IF;

    SELECT COUNT(*)
    INTO duplicate_state_count
    FROM (
        SELECT bid_notice_id
        FROM bid_notice_base_amount_collection_states
        GROUP BY bid_notice_id
        HAVING COUNT(*) > 1
    ) duplicate_states;

    IF duplicate_state_count > 0 THEN
        RAISE EXCEPTION
            '공고당 collection state가 한 건을 초과합니다. count=%',
            duplicate_state_count;
    END IF;

    SELECT COUNT(*)
    INTO duplicate_notice_value_count
    FROM (
        SELECT bid_notice_id
        FROM bid_notice_base_amounts
        WHERE scope = 'NOTICE'
          AND deleted_at IS NULL
        GROUP BY bid_notice_id
        HAVING COUNT(*) > 1
    ) duplicate_values;

    IF duplicate_notice_value_count > 0 THEN
        RAISE EXCEPTION
            '공고당 활성 NOTICE 공식 값이 한 건을 초과합니다. count=%',
            duplicate_notice_value_count;
    END IF;
END
$$;

ALTER TABLE bid_notice_base_amount_collection_states
    DROP CONSTRAINT fk_bn_base_amount_collection_state_last_payload,
    DROP CONSTRAINT chk_bn_base_amount_collection_state_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_collection_state_evaluation_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_collection_state_pure_cost_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_collection_state_available_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_state_environment_cost_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_state_guarantee_fee_non_negative,
    DROP CONSTRAINT chk_bn_base_amount_collection_state_publication_payload;

ALTER TABLE bid_notice_base_amount_collection_states
    DROP COLUMN base_amount,
    DROP COLUMN evaluation_base_amount,
    DROP COLUMN pure_construction_cost,
    DROP COLUMN available_amount,
    DROP COLUMN base_amount_opened_at,
    DROP COLUMN source_input_at,
    DROP COLUMN reserve_price_range_begin_rate,
    DROP COLUMN reserve_price_range_end_rate,
    DROP COLUMN difficulty_coefficient,
    DROP COLUMN other_general_expense_base_rate,
    DROP COLUMN general_management_base_rate,
    DROP COLUMN profit_base_rate,
    DROP COLUMN labor_cost_base_rate,
    DROP COLUMN environment_conservation_cost,
    DROP COLUMN subcontract_payment_guarantee_fee,
    DROP COLUMN remark1,
    DROP COLUMN remark2,
    DROP COLUMN bid_classification_no,
    DROP COLUMN last_source_payload_id,
    ADD COLUMN last_complete_snapshot_at TIMESTAMPTZ,
    ADD COLUMN last_complete_source_payload_id BIGINT;

ALTER TABLE bid_notice_base_amount_collection_states
    ADD CONSTRAINT fk_bn_base_amount_collection_state_complete_payload
        FOREIGN KEY (last_complete_source_payload_id)
        REFERENCES bid_notice_base_amount_source_payloads(id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT chk_bn_base_amount_collection_state_complete_snapshot
        CHECK (
            (last_complete_snapshot_at IS NULL AND last_complete_source_payload_id IS NULL)
            OR
            (last_complete_snapshot_at IS NOT NULL AND last_complete_source_payload_id IS NOT NULL)
        );

UPDATE bid_notice_a_values a_value
SET acquisition_status = 'NOT_APPLICABLE',
    is_applicable = FALSE,
    next_check_at = NULL,
    recheck_ended_at = NULL,
    recheck_end_reason = NULL,
    updated_at = CURRENT_TIMESTAMP
FROM bid_notices notice
WHERE notice.id = a_value.bid_notice_id
  AND notice.bid_type IN ('GOODS', 'SERVICE')
  AND (
      a_value.acquisition_status IS DISTINCT FROM 'NOT_APPLICABLE'
      OR a_value.is_applicable IS DISTINCT FROM FALSE
      OR a_value.next_check_at IS NOT NULL
      OR a_value.recheck_ended_at IS NOT NULL
      OR a_value.recheck_end_reason IS NOT NULL
  );

DO
$$
DECLARE
    invalid_snapshot_pair_count BIGINT;
    invalid_non_construction_a_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO invalid_snapshot_pair_count
    FROM bid_notice_base_amount_collection_states
    WHERE (last_complete_snapshot_at IS NULL) <> (last_complete_source_payload_id IS NULL);

    IF invalid_snapshot_pair_count > 0 THEN
        RAISE EXCEPTION
            '완전 단건 snapshot 시각과 payload 연결이 함께 존재하지 않습니다. count=%',
            invalid_snapshot_pair_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_non_construction_a_count
    FROM bid_notice_a_values a_value
    JOIN bid_notices notice ON notice.id = a_value.bid_notice_id
    WHERE notice.bid_type IN ('GOODS', 'SERVICE')
      AND (
          a_value.acquisition_status IS DISTINCT FROM 'NOT_APPLICABLE'
          OR a_value.is_applicable IS DISTINCT FROM FALSE
          OR a_value.next_check_at IS NOT NULL
      );

    IF invalid_non_construction_a_count > 0 THEN
        RAISE EXCEPTION
            '물품·용역 A 상태가 NOT_APPLICABLE로 정렬되지 않았습니다. count=%',
            invalid_non_construction_a_count;
    END IF;
END
$$;
