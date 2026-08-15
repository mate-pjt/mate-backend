-- 기존 공고의 낙찰하한율을 보존된 최신 공고 목록 원문에서 복구한다.
WITH latest_source_item AS (
    SELECT DISTINCT ON (notice.id)
        notice.id AS bid_notice_id,
        NULLIF(BTRIM(item ->> 'sucsfbidLwltRate'), '') AS lower_bound_rate_text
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
            WHEN lower_bound_rate_text ~ '^[0-9]{1,3}(\.[0-9]{1,3})?$'
             AND pg_input_is_valid(lower_bound_rate_text, 'numeric')
             AND lower_bound_rate_text::numeric BETWEEN 0 AND 100
                THEN lower_bound_rate_text::numeric(5, 3)
        END AS lower_bound_rate
    FROM latest_source_item
)
UPDATE bid_notices notice
SET lower_bound_rate = normalized.lower_bound_rate,
    updated_at = CURRENT_TIMESTAMP
FROM normalized
WHERE notice.id = normalized.bid_notice_id
  AND notice.lower_bound_rate IS NULL
  AND normalized.lower_bound_rate IS NOT NULL;
