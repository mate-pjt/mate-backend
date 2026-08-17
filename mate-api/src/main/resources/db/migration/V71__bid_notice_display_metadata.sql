ALTER TABLE bid_notices
    RENAME COLUMN joint_venture_method TO joint_supply_method_name;

ALTER TABLE bid_notices
    RENAME COLUMN is_performance_record_required TO performance_competition;

ALTER TABLE bid_notices
    RENAME COLUMN is_cross_market_allowed TO mutual_market_entry_allowed;

ALTER TABLE bid_notices
    ALTER COLUMN performance_competition DROP DEFAULT,
    ALTER COLUMN performance_competition DROP NOT NULL,
    ALTER COLUMN mutual_market_entry_allowed DROP DEFAULT,
    ALTER COLUMN mutual_market_entry_allowed DROP NOT NULL,
    ADD COLUMN reference_number VARCHAR(105),
    ADD COLUMN vat_amount BIGINT,
    ADD COLUMN price_decision_method_name VARCHAR(20),
    ADD COLUMN successful_bid_method_standard VARCHAR(500),
    ADD COLUMN international_bid BOOLEAN,
    ADD COLUMN rebid_allowed BOOLEAN,
    ADD COLUMN bid_security_creditor_name VARCHAR(200),
    ADD COLUMN joint_supply_method_code VARCHAR(15),
    ADD COLUMN joint_supply_agreement_receipt_method VARCHAR(500),
    ADD COLUMN joint_supply_agreement_deadline_at TIMESTAMPTZ,
    ADD COLUMN manufacturing_restriction_required BOOLEAN,
    ADD COLUMN regional_mandatory_joint_contract_rule VARCHAR(30);

-- 두 legacy 컬럼은 runtime mapper가 원문을 연결하지 않아 false가 원천 사실이 아니었다.
UPDATE bid_notices
SET performance_competition = NULL,
    mutual_market_entry_allowed = NULL;

CREATE TEMP TABLE mat96_bid_notice_backfill_candidates ON COMMIT DROP AS
WITH source_items AS (
    SELECT
        notice.id AS bid_notice_id,
        notice.bid_type,
        notice.source_version_at,
        payload.id AS payload_id,
        payload.fetched_at,
        item
    FROM bid_notices notice
    JOIN nara_collection_run_notices run_notice
      ON run_notice.bid_notice_id = notice.id
     AND run_notice.bid_ntce_no = notice.bid_ntce_no
     AND run_notice.bid_ntce_ord = notice.bid_ntce_ord
     AND run_notice.deleted_at IS NULL
    JOIN bid_notice_source_payloads payload
      ON payload.id = run_notice.source_payload_id
     AND payload.collection_run_id = run_notice.collection_run_id
     AND payload.collection_operation = 'BID_NOTICE_LIST'
     AND payload.deleted_at IS NULL
    JOIN nara_collection_runs collection_run
      ON collection_run.id = run_notice.collection_run_id
     AND collection_run.deleted_at IS NULL
    CROSS JOIN LATERAL jsonb_array_elements(
        CASE
            WHEN jsonb_typeof(payload.payload_json #> '{response,body,items,item}') = 'array'
                THEN payload.payload_json #> '{response,body,items,item}'
            WHEN jsonb_typeof(payload.payload_json #> '{response,body,items,item}') = 'object'
                THEN jsonb_build_array(payload.payload_json #> '{response,body,items,item}')
            WHEN jsonb_typeof(payload.payload_json #> '{response,body,items}') = 'array'
                THEN payload.payload_json #> '{response,body,items}'
            ELSE '[]'::jsonb
        END
    ) item
    WHERE notice.source_version_at IS NOT NULL
      AND item ->> 'bidNtceNo' = notice.bid_ntce_no
      AND item ->> 'bidNtceOrd' = notice.bid_ntce_ord
), versioned AS (
    SELECT
        source_items.*,
        CASE
            -- nonblank chgDt is authoritative. Invalid chgDt never falls back to rgstDt.
            WHEN NULLIF(BTRIM(item ->> 'chgDt'), '') IS NOT NULL THEN
                CASE
                    WHEN jsonb_typeof(item -> 'chgDt') = 'string'
                     AND BTRIM(item ->> 'chgDt') ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}$'
                     AND pg_input_is_valid(BTRIM(item ->> 'chgDt'), 'timestamp without time zone')
                        THEN BTRIM(item ->> 'chgDt')::timestamp AT TIME ZONE 'Asia/Seoul'
                END
            ELSE
                CASE
                    WHEN jsonb_typeof(item -> 'rgstDt') = 'string'
                     AND BTRIM(item ->> 'rgstDt') ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}$'
                     AND pg_input_is_valid(BTRIM(item ->> 'rgstDt'), 'timestamp without time zone')
                        THEN BTRIM(item ->> 'rgstDt')::timestamp AT TIME ZONE 'Asia/Seoul'
                END
        END AS raw_source_version_at
    FROM source_items
), matching AS (
    SELECT *
    FROM versioned
    WHERE raw_source_version_at = source_version_at
), extracted AS (
    SELECT
        matching.*,
        CASE bid_type
            WHEN 'CONSTRUCTION' THEN NULLIF(BTRIM(item ->> 'bdgtAmt'), '')
            WHEN 'GOODS' THEN NULLIF(BTRIM(item ->> 'asignBdgtAmt'), '')
            WHEN 'SERVICE' THEN NULLIF(BTRIM(item ->> 'asignBdgtAmt'), '')
        END AS budget_text,
        CASE bid_type
            WHEN 'CONSTRUCTION' THEN item -> 'bdgtAmt'
            WHEN 'GOODS' THEN item -> 'asignBdgtAmt'
            WHEN 'SERVICE' THEN item -> 'asignBdgtAmt'
        END AS budget_node,
        NULLIF(BTRIM(item ->> 'presmptPrce'), '') AS estimated_price_text,
        NULLIF(BTRIM(item ->> 'VAT'), '') AS vat_text,
        NULLIF(BTRIM(item ->> 'refNo'), '') AS reference_number,
        NULLIF(BTRIM(item ->> 'prearngPrceDcsnMthdNm'), '') AS price_decision_method_name,
        NULLIF(BTRIM(item ->> 'sucsfbidMthdAppStd'), '') AS successful_bid_method_standard,
        NULLIF(BTRIM(item ->> 'crdtrNm'), '') AS bid_security_creditor_name,
        NULLIF(BTRIM(item ->> 'cmmnSpldmdMethdCd'), '') AS joint_supply_method_code,
        NULLIF(BTRIM(item ->> 'cmmnSpldmdMethdNm'), '') AS joint_supply_method_name,
        NULLIF(BTRIM(item ->> 'cmmnSpldmdAgrmntRcptdocMethd'), '') AS agreement_receipt_method,
        NULLIF(BTRIM(item ->> 'cmmnSpldmdAgrmntClseDt'), '') AS agreement_deadline_text,
        NULLIF(BTRIM(item ->> 'intrbidYn'), '') AS international_bid_text,
        NULLIF(BTRIM(item ->> 'rbidPermsnYn'), '') AS rebid_allowed_text,
        NULLIF(BTRIM(item ->> 'arsltCmptYn'), '') AS performance_competition_text,
        NULLIF(BTRIM(item ->> 'mnfctYn'), '') AS manufacturing_restriction_text,
        NULLIF(BTRIM(item ->> 'mtltyAdvcPsblYn'), '') AS mutual_market_entry_text,
        NULLIF(BTRIM(item ->> 'rgnDutyJntcontrctYn'), '') AS regional_mandatory_text
    FROM matching
), trusted AS MATERIALIZED (
    SELECT *
    FROM extracted
    WHERE (budget_text IS NULL OR (
              jsonb_typeof(budget_node) IN ('string', 'number')
          AND budget_text ~ '^[0-9]+$'
          AND pg_input_is_valid(budget_text, 'bigint')
          ))
      AND (estimated_price_text IS NULL OR (
              jsonb_typeof(item -> 'presmptPrce') IN ('string', 'number')
          AND estimated_price_text ~ '^[0-9]+$'
          AND pg_input_is_valid(estimated_price_text, 'bigint')
          ))
      AND (vat_text IS NULL OR (
              jsonb_typeof(item -> 'VAT') IN ('string', 'number')
          AND vat_text ~ '^[0-9]+$'
          AND pg_input_is_valid(vat_text, 'bigint')
          ))
      AND CASE
          WHEN estimated_price_text IS NULL OR vat_text IS NULL THEN TRUE
          WHEN pg_input_is_valid(estimated_price_text, 'bigint')
           AND pg_input_is_valid(vat_text, 'bigint')
              THEN estimated_price_text::numeric + vat_text::numeric <= 9223372036854775807
          ELSE FALSE
      END
      AND (reference_number IS NULL OR (
              jsonb_typeof(item -> 'refNo') = 'string'
          AND length(reference_number) <= 105
          AND reference_number !~ '[[:cntrl:]]'
          ))
      AND (price_decision_method_name IS NULL OR (
              jsonb_typeof(item -> 'prearngPrceDcsnMthdNm') = 'string'
          AND length(price_decision_method_name) <= 20
          AND price_decision_method_name !~ '[[:cntrl:]]'
          ))
      AND (successful_bid_method_standard IS NULL OR (
              jsonb_typeof(item -> 'sucsfbidMthdAppStd') = 'string'
          AND length(successful_bid_method_standard) <= 500
          AND successful_bid_method_standard !~ '[[:cntrl:]]'
          ))
      AND (bid_security_creditor_name IS NULL OR (
              jsonb_typeof(item -> 'crdtrNm') = 'string'
          AND length(bid_security_creditor_name) <= 200
          AND bid_security_creditor_name !~ '[[:cntrl:]]'
          ))
      AND (joint_supply_method_code IS NULL OR (
              jsonb_typeof(item -> 'cmmnSpldmdMethdCd') = 'string'
          AND length(joint_supply_method_code) <= 15
          AND joint_supply_method_code !~ '[[:cntrl:]]'
          ))
      AND (joint_supply_method_name IS NULL OR (
              jsonb_typeof(item -> 'cmmnSpldmdMethdNm') = 'string'
          AND length(joint_supply_method_name) <= 50
          AND joint_supply_method_name !~ '[[:cntrl:]]'
          ))
      AND (agreement_receipt_method IS NULL OR (
              jsonb_typeof(item -> 'cmmnSpldmdAgrmntRcptdocMethd') = 'string'
          AND length(agreement_receipt_method) <= 500
          AND agreement_receipt_method !~ '[[:cntrl:]]'
          ))
      AND (agreement_deadline_text IS NULL OR (
              jsonb_typeof(item -> 'cmmnSpldmdAgrmntClseDt') = 'string'
          AND agreement_deadline_text ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}(:[0-9]{2})?$'
          AND pg_input_is_valid(agreement_deadline_text, 'timestamp without time zone')
          ))
      AND (international_bid_text IS NULL OR international_bid_text IN ('Y', 'N'))
      AND (rebid_allowed_text IS NULL OR rebid_allowed_text IN ('Y', 'N'))
      AND (
          (bid_type IN ('CONSTRUCTION', 'SERVICE') AND (performance_competition_text IS NULL OR performance_competition_text IN ('Y', 'N')))
          OR (bid_type = 'GOODS' AND performance_competition_text IS NULL)
      )
      AND (
          (bid_type IN ('SERVICE', 'GOODS') AND (manufacturing_restriction_text IS NULL OR manufacturing_restriction_text IN ('Y', 'N')))
          OR (bid_type = 'CONSTRUCTION' AND manufacturing_restriction_text IS NULL)
      )
      AND (
          (bid_type = 'CONSTRUCTION' AND (mutual_market_entry_text IS NULL OR mutual_market_entry_text IN ('Y', 'N')))
          OR (bid_type IN ('SERVICE', 'GOODS') AND mutual_market_entry_text IS NULL)
      )
      AND (
          (bid_type = 'CONSTRUCTION' AND (regional_mandatory_text IS NULL OR regional_mandatory_text IN ('Y', 'N')))
          OR (bid_type IN ('SERVICE', 'GOODS') AND regional_mandatory_text IS NULL)
      )
), normalized AS (
    SELECT
        bid_notice_id,
        fetched_at,
        payload_id,
        budget_text::bigint AS budget_amount,
        estimated_price_text::bigint AS estimated_price,
        vat_text::bigint AS vat_amount,
        reference_number,
        price_decision_method_name,
        successful_bid_method_standard,
        CASE international_bid_text WHEN 'Y' THEN TRUE WHEN 'N' THEN FALSE END AS international_bid,
        CASE rebid_allowed_text WHEN 'Y' THEN TRUE WHEN 'N' THEN FALSE END AS rebid_allowed,
        bid_security_creditor_name,
        joint_supply_method_code,
        joint_supply_method_name,
        agreement_receipt_method,
        CASE WHEN agreement_deadline_text IS NOT NULL
            THEN agreement_deadline_text::timestamp AT TIME ZONE 'Asia/Seoul'
        END AS agreement_deadline_at,
        CASE performance_competition_text WHEN 'Y' THEN TRUE WHEN 'N' THEN FALSE END AS performance_competition,
        CASE manufacturing_restriction_text WHEN 'Y' THEN TRUE WHEN 'N' THEN FALSE END AS manufacturing_restriction_required,
        CASE mutual_market_entry_text WHEN 'Y' THEN TRUE WHEN 'N' THEN FALSE END AS mutual_market_entry_allowed,
        CASE regional_mandatory_text WHEN 'Y' THEN 'APPLICABLE' WHEN 'N' THEN 'REFER_TO_NOTICE' END
            AS regional_mandatory_joint_contract_rule
    FROM trusted
)
SELECT
    normalized.*,
    jsonb_build_object(
        'budgetAmount', budget_amount,
        'estimatedPrice', estimated_price,
        'vatAmount', vat_amount,
        'referenceNumber', reference_number,
        'priceDecisionMethodName', price_decision_method_name,
        'successfulBidMethodStandard', successful_bid_method_standard,
        'internationalBid', international_bid,
        'rebidAllowed', rebid_allowed,
        'bidSecurityCreditorName', bid_security_creditor_name,
        'jointSupplyMethodCode', joint_supply_method_code,
        'jointSupplyMethodName', joint_supply_method_name,
        'agreementReceiptMethod', agreement_receipt_method,
        'agreementDeadlineAt', agreement_deadline_at,
        'performanceCompetition', performance_competition,
        'manufacturingRestrictionRequired', manufacturing_restriction_required,
        'mutualMarketEntryAllowed', mutual_market_entry_allowed,
        'regionalMandatoryJointContractRule', regional_mandatory_joint_contract_rule
    ) AS normalized_fingerprint
FROM normalized;

DO $$
DECLARE
    conflict_count BIGINT;
BEGIN
    SELECT COUNT(*)
    INTO conflict_count
    FROM (
        SELECT bid_notice_id
        FROM mat96_bid_notice_backfill_candidates
        GROUP BY bid_notice_id
        HAVING COUNT(DISTINCT normalized_fingerprint) > 1
    ) conflicts;

    IF conflict_count > 0 THEN
        RAISE EXCEPTION
            '같은 현재 source version의 공고 원문 정규화 결과가 서로 다릅니다. conflict_count=%',
            conflict_count;
    END IF;
END
$$;

WITH selected AS (
    SELECT DISTINCT ON (bid_notice_id) *
    FROM mat96_bid_notice_backfill_candidates
    ORDER BY bid_notice_id, fetched_at DESC, payload_id DESC
)
UPDATE bid_notices notice
SET budget_amount = selected.budget_amount,
    estimated_price = selected.estimated_price,
    vat_amount = selected.vat_amount,
    reference_number = selected.reference_number,
    price_decision_method_name = selected.price_decision_method_name,
    successful_bid_method_standard = selected.successful_bid_method_standard,
    international_bid = selected.international_bid,
    rebid_allowed = selected.rebid_allowed,
    bid_security_creditor_name = selected.bid_security_creditor_name,
    joint_supply_method_code = selected.joint_supply_method_code,
    joint_supply_method_name = selected.joint_supply_method_name,
    joint_supply_agreement_receipt_method = selected.agreement_receipt_method,
    joint_supply_agreement_deadline_at = selected.agreement_deadline_at,
    performance_competition = selected.performance_competition,
    manufacturing_restriction_required = selected.manufacturing_restriction_required,
    mutual_market_entry_allowed = selected.mutual_market_entry_allowed,
    regional_mandatory_joint_contract_rule = selected.regional_mandatory_joint_contract_rule,
    updated_at = CURRENT_TIMESTAMP
FROM selected
WHERE notice.id = selected.bid_notice_id;

ALTER TABLE bid_notices
    DROP COLUMN is_joint_venture_mandatory,
    ADD CONSTRAINT chk_bid_notices_budget_amount_non_negative
        CHECK (budget_amount IS NULL OR budget_amount >= 0),
    ADD CONSTRAINT chk_bid_notices_estimated_price_non_negative
        CHECK (estimated_price IS NULL OR estimated_price >= 0),
    ADD CONSTRAINT chk_bid_notices_vat_amount_non_negative
        CHECK (vat_amount IS NULL OR vat_amount >= 0),
    ADD CONSTRAINT chk_bid_notices_regional_mandatory_rule
        CHECK (
            regional_mandatory_joint_contract_rule IS NULL
            OR regional_mandatory_joint_contract_rule IN ('APPLICABLE', 'REFER_TO_NOTICE')
        ),
    ADD CONSTRAINT chk_bid_notices_metadata_applicability
        CHECK (
            (bid_type <> 'GOODS' OR performance_competition IS NULL)
            AND (bid_type <> 'CONSTRUCTION' OR manufacturing_restriction_required IS NULL)
            AND (bid_type = 'CONSTRUCTION' OR mutual_market_entry_allowed IS NULL)
            AND (bid_type = 'CONSTRUCTION' OR regional_mandatory_joint_contract_rule IS NULL)
        );
