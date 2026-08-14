-- V43 이전에 적재된 공고의 공개 표시 필드를 보존된 공고 목록 원문에서 복구한다.
-- 공사 지역은 별도 API가 아니라 공사 공고 원문의 cnstrtsiteRgnNm을 사용한다.
WITH latest_source_item AS (
    SELECT DISTINCT ON (notice.id)
        notice.id AS bid_notice_id,
        NULLIF(BTRIM(item ->> 'bidNtceDt'), '') AS notice_published_at_text,
        NULLIF(BTRIM(item ->> 'bidQlfctRgstDt'), '') AS qualification_deadline_text,
        NULLIF(BTRIM(item ->> 'cntrctCnclsMthdNm'), '') AS contract_method_text,
        NULLIF(BTRIM(item ->> 'sucsfbidMthdNm'), '') AS successful_bid_method,
        NULLIF(BTRIM(item ->> 'cnstrtsiteRgnNm'), '') AS construction_region_name
    FROM bid_notices notice
    JOIN nara_collection_run_notices run_notice
      ON run_notice.bid_notice_id = notice.id
     AND run_notice.deleted_at IS NULL
    JOIN bid_notice_source_payloads payload
      ON payload.id = run_notice.source_payload_id
     AND payload.deleted_at IS NULL
    CROSS JOIN LATERAL jsonb_array_elements(
        CASE
            WHEN jsonb_typeof(payload.payload_json #> '{response,body,items}') = 'array'
                THEN payload.payload_json #> '{response,body,items}'
            ELSE '[]'::jsonb
        END
    ) item
    WHERE item ->> 'bidNtceNo' = notice.bid_ntce_no
      AND item ->> 'bidNtceOrd' = notice.bid_ntce_ord
    ORDER BY notice.id, payload.fetched_at DESC, payload.id DESC
), normalized AS (
    SELECT
        bid_notice_id,
        CASE
            WHEN notice_published_at_text ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}(:[0-9]{2})?$'
             AND pg_input_is_valid(notice_published_at_text, 'timestamp without time zone')
                THEN notice_published_at_text::timestamp AT TIME ZONE 'Asia/Seoul'
        END AS notice_published_at,
        CASE
            WHEN qualification_deadline_text ~ '^[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}(:[0-9]{2})?$'
             AND pg_input_is_valid(qualification_deadline_text, 'timestamp without time zone')
                THEN qualification_deadline_text::timestamp AT TIME ZONE 'Asia/Seoul'
        END AS qualification_deadline_at,
        CASE contract_method_text
            WHEN '일반경쟁' THEN 'GENERAL'
            WHEN '제한경쟁' THEN 'LIMITED'
            WHEN '지명경쟁' THEN 'NOMINATION'
            WHEN '수의계약' THEN 'PRIVATE'
        END AS contract_method,
        successful_bid_method,
        construction_region_name
    FROM latest_source_item
)
UPDATE bid_notices notice
SET notice_published_at = COALESCE(notice.notice_published_at, normalized.notice_published_at),
    bid_qualification_registration_deadline_at = COALESCE(
        notice.bid_qualification_registration_deadline_at,
        normalized.qualification_deadline_at
    ),
    contract_method = COALESCE(notice.contract_method, normalized.contract_method),
    successful_bid_method = COALESCE(notice.successful_bid_method, normalized.successful_bid_method),
    ordering_region_name = CASE
        WHEN notice.bid_type = 'CONSTRUCTION'
         AND (notice.ordering_region_name IS NULL OR notice.ordering_region_name = '기타(API 추가조회 필요)')
            THEN normalized.construction_region_name
        ELSE notice.ordering_region_name
    END,
    updated_at = CURRENT_TIMESTAMP
FROM normalized
WHERE notice.id = normalized.bid_notice_id
  AND (
      (notice.notice_published_at IS NULL AND normalized.notice_published_at IS NOT NULL)
      OR (
          notice.bid_qualification_registration_deadline_at IS NULL
          AND normalized.qualification_deadline_at IS NOT NULL
      )
      OR (notice.contract_method IS NULL AND normalized.contract_method IS NOT NULL)
      OR (notice.successful_bid_method IS NULL AND normalized.successful_bid_method IS NOT NULL)
      OR (
          notice.bid_type = 'CONSTRUCTION'
          AND (notice.ordering_region_name IS NULL OR notice.ordering_region_name = '기타(API 추가조회 필요)')
          AND normalized.construction_region_name IS NOT NULL
      )
  );
