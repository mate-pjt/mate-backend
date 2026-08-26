-- 회사의 법적 소재지를 공고 참가 지역 필터에 재사용할 수 있도록 현재 지역 마스터를 참조한다.
ALTER TABLE companies
    ADD COLUMN region_id BIGINT,
    ADD CONSTRAINT fk_companies_region
        FOREIGN KEY (region_id)
        REFERENCES regions(id)
        ON DELETE RESTRICT;

CREATE INDEX idx_companies_region_id
    ON companies(region_id)
    WHERE region_id IS NOT NULL
      AND deleted_at IS NULL;

-- 주소 맨 앞과 일치하는 현재 지역명 중 계층이 가장 깊고 이름이 가장 긴 단일 지역만 채운다.
-- 같은 우선순위에 서로 다른 지역이 남으면 추측하지 않고 region_id를 비워 둔다.
WITH normalized_companies AS (
    SELECT
        id AS company_id,
        regexp_replace(btrim(base_address), '\s+', ' ', 'g') AS normalized_address
    FROM companies
    WHERE region_id IS NULL
      AND base_address IS NOT NULL
      AND btrim(base_address) <> ''
      AND deleted_at IS NULL
),
prefix_candidates AS (
    SELECT DISTINCT
        company.company_id,
        region.id AS region_id,
        region.depth,
        char_length(region_name.normalized_name) AS matched_name_length
    FROM normalized_companies company
    JOIN region_names region_name
      ON strpos(company.normalized_address || ' ', region_name.normalized_name || ' ') = 1
    JOIN regions region
      ON region.id = region_name.region_id
    WHERE region.is_active = TRUE
      AND region.deleted_at IS NULL
      AND region_name.deleted_at IS NULL
      AND region_name.name_type IN (
          'OFFICIAL_FULL_NAME',
          'OFFICIAL_NAME',
          'OLD_NAME',
          'ALIAS',
          'ABBREVIATION'
      )
      AND (region_name.valid_from IS NULL OR region_name.valid_from <= CURRENT_DATE)
      AND (region_name.valid_to IS NULL OR CURRENT_DATE < region_name.valid_to)
),
ranked_candidates AS (
    SELECT
        candidate.*,
        dense_rank() OVER (
            PARTITION BY candidate.company_id
            ORDER BY candidate.depth DESC, candidate.matched_name_length DESC
        ) AS specificity_rank
    FROM prefix_candidates candidate
),
resolved_companies AS (
    SELECT
        company_id,
        min(region_id) AS region_id
    FROM ranked_candidates
    WHERE specificity_rank = 1
    GROUP BY company_id
    HAVING count(DISTINCT region_id) = 1
)
UPDATE companies company
SET region_id = resolved.region_id
FROM resolved_companies resolved
WHERE company.id = resolved.company_id
  AND company.region_id IS NULL;
