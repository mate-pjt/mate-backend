-- MAT-41 Contract migration.
--
-- 운영 데이터가 없고 구버전과 신버전을 동시에 실행하는 rolling deployment가 아닌
-- MVP 개발 환경이므로 조회 전환과 구식 컬럼 제거를 같은 변경 단위에서 적용한다.
-- 운영 환경에서는 Expand, backfill/검증, read 전환, Contract를 별도 배포로 분리해야 한다.

DO
$$
DECLARE
    missing_base_state_count BIGINT;
    missing_a_state_count BIGINT;
    base_amount_mismatch_count BIGINT;
    pure_cost_mismatch_count BIGINT;
    a_applicability_mismatch_count BIGINT;
    invalid_publication_state_count BIGINT;
BEGIN
    -- soft-delete된 공고까지 포함해 구식 컬럼 제거로 데이터가 조용히 유실되지 않게 한다.
    SELECT COUNT(*)
    INTO missing_base_state_count
    FROM bid_notices notice
    LEFT JOIN bid_notice_base_amounts base_amount
      ON base_amount.bid_notice_id = notice.id
    WHERE base_amount.id IS NULL;

    IF missing_base_state_count > 0 THEN
        RAISE EXCEPTION
            '기초금액 상태가 연결되지 않은 공고가 존재합니다. count=%',
            missing_base_state_count;
    END IF;

    SELECT COUNT(*)
    INTO missing_a_state_count
    FROM bid_notices notice
    LEFT JOIN bid_notice_a_values a_value
      ON a_value.bid_notice_id = notice.id
    WHERE a_value.id IS NULL;

    IF missing_a_state_count > 0 THEN
        RAISE EXCEPTION
            'A 획득 상태가 연결되지 않은 공고가 존재합니다. count=%',
            missing_a_state_count;
    END IF;

    SELECT COUNT(*)
    INTO base_amount_mismatch_count
    FROM bid_notices notice
    JOIN bid_notice_base_amounts base_amount
      ON base_amount.bid_notice_id = notice.id
    WHERE notice.base_price IS NOT NULL
      AND base_amount.base_amount IS DISTINCT FROM notice.base_price;

    IF base_amount_mismatch_count > 0 THEN
        RAISE EXCEPTION
            '구식 기초금액과 신규 기초금액이 일치하지 않습니다. count=%',
            base_amount_mismatch_count;
    END IF;

    SELECT COUNT(*)
    INTO pure_cost_mismatch_count
    FROM bid_notices notice
    JOIN bid_notice_base_amounts base_amount
      ON base_amount.bid_notice_id = notice.id
    WHERE notice.pure_construction_cost IS NOT NULL
      AND base_amount.pure_construction_cost IS DISTINCT FROM notice.pure_construction_cost;

    IF pure_cost_mismatch_count > 0 THEN
        RAISE EXCEPTION
            '구식 순공사비와 신규 순공사비가 일치하지 않습니다. count=%',
            pure_cost_mismatch_count;
    END IF;

    SELECT COUNT(*)
    INTO a_applicability_mismatch_count
    FROM bid_notices notice
    JOIN bid_notice_a_values a_value
      ON a_value.bid_notice_id = notice.id
    WHERE notice.has_a_value = TRUE
      AND a_value.is_applicable IS DISTINCT FROM TRUE;

    IF a_applicability_mismatch_count > 0 THEN
        RAISE EXCEPTION
            '구식 A 존재 여부와 신규 A 적용 여부가 일치하지 않습니다. count=%',
            a_applicability_mismatch_count;
    END IF;

    SELECT COUNT(*)
    INTO invalid_publication_state_count
    FROM bid_notice_base_amounts
    WHERE (
        publication_status = 'PUBLISHED'
        AND (
            base_amount IS NULL
            OR source_input_at IS NULL
            OR last_source_payload_id IS NULL
        )
    )
    OR (
        publication_status <> 'PUBLISHED'
        AND base_amount IS NOT NULL
    );

    IF invalid_publication_state_count > 0 THEN
        RAISE EXCEPTION
            '기초금액 공개 상태와 금액·출처 정보의 조합이 올바르지 않습니다. count=%',
            invalid_publication_state_count;
    END IF;
END
$$;

ALTER TABLE bid_notice_base_amounts
    ADD CONSTRAINT chk_bid_notice_base_amount_publication_payload
    CHECK (
        (
            publication_status = 'PUBLISHED'
            AND base_amount IS NOT NULL
            AND source_input_at IS NOT NULL
            AND last_source_payload_id IS NOT NULL
        )
        OR
        (
            publication_status <> 'PUBLISHED'
            AND base_amount IS NULL
        )
    );

ALTER TABLE bid_notices
    DROP COLUMN base_price,
    DROP COLUMN has_a_value,
    DROP COLUMN pure_construction_cost;
