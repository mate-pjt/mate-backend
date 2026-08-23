-- 제한 boolean은 목록 공고 원문이 아니라 마지막으로 정상 확정된 제한 결과가 소유한다.
-- 이 migration은 이력을 만들지 않고 공고별 현재 공식 결과 한 벌만 저장한다.

CREATE TABLE bid_notice_participation_region_publications (
    bid_notice_id BIGINT PRIMARY KEY,
    outcome VARCHAR(30) NOT NULL,
    collection_run_id BIGINT NOT NULL,
    published_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_region_publication_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE CASCADE,
    CONSTRAINT fk_bn_region_publication_run
        FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bn_region_publication_outcome
        CHECK (outcome IN ('HAS_ROWS', 'NO_ROWS'))
);

CREATE INDEX idx_bn_region_publication_run
    ON bid_notice_participation_region_publications(collection_run_id);

CREATE INDEX idx_bn_region_publication_outcome
    ON bid_notice_participation_region_publications(outcome, bid_notice_id);

CREATE TABLE bid_notice_participation_region_current_items (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    region_id BIGINT,
    source_payload_id BIGINT NOT NULL,
    raw_region_name VARCHAR(200) NOT NULL,
    normalized_region_name VARCHAR(200),
    mapping_status VARCHAR(40) NOT NULL,
    limit_sequence_no INTEGER,
    display_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_region_current_publication
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notice_participation_region_publications(bid_notice_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bn_region_current_region
        FOREIGN KEY (region_id) REFERENCES regions(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_region_current_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_participation_region_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bn_region_current_raw_name CHECK (btrim(raw_region_name) <> ''),
    CONSTRAINT chk_bn_region_current_normalized_name
        CHECK (normalized_region_name IS NULL OR btrim(normalized_region_name) <> ''),
    CONSTRAINT chk_bn_region_current_mapping_status
        CHECK (mapping_status IN ('MATCHED_EXACT', 'MATCHED_BY_NORMALIZATION', 'MATCHED_BY_ALIAS', 'NEEDS_REVIEW', 'UNMATCHED')),
    CONSTRAINT chk_bn_region_current_limit_sequence
        CHECK (limit_sequence_no IS NULL OR limit_sequence_no > 0),
    CONSTRAINT chk_bn_region_current_display_order CHECK (display_order > 0),
    CONSTRAINT uq_bn_region_current_display_order UNIQUE (bid_notice_id, display_order)
);

CREATE UNIQUE INDEX uq_bn_region_current_identity
    ON bid_notice_participation_region_current_items(
        bid_notice_id,
        COALESCE(limit_sequence_no, -1),
        raw_region_name
    );

CREATE INDEX idx_bn_region_current_region
    ON bid_notice_participation_region_current_items(region_id)
    WHERE region_id IS NOT NULL;

CREATE TABLE bid_notice_license_limit_publications (
    bid_notice_id BIGINT PRIMARY KEY,
    outcome VARCHAR(30) NOT NULL,
    collection_run_id BIGINT NOT NULL,
    source_payload_id BIGINT,
    final_industry_fingerprint VARCHAR(64),
    published_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_license_publication_notice
        FOREIGN KEY (bid_notice_id) REFERENCES bid_notices(id) ON DELETE CASCADE,
    CONSTRAINT fk_bn_license_publication_run
        FOREIGN KEY (collection_run_id) REFERENCES nara_collection_runs(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bn_license_publication_payload
        FOREIGN KEY (source_payload_id)
        REFERENCES bid_notice_license_limit_source_payloads(id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_bn_license_publication_outcome
        CHECK (outcome IN ('HAS_ROWS', 'NO_ROWS')),
    CONSTRAINT chk_bn_license_publication_payload
        CHECK (
            (outcome = 'HAS_ROWS' AND source_payload_id IS NOT NULL)
            OR (outcome = 'NO_ROWS' AND source_payload_id IS NULL)
        ),
    CONSTRAINT chk_bn_license_publication_final_fingerprint
        CHECK (final_industry_fingerprint IS NULL OR btrim(final_industry_fingerprint) <> '')
);

CREATE INDEX idx_bn_license_publication_run
    ON bid_notice_license_limit_publications(collection_run_id);

CREATE INDEX idx_bn_license_publication_source
    ON bid_notice_license_limit_publications(source_payload_id)
    WHERE source_payload_id IS NOT NULL;

CREATE INDEX idx_bn_license_publication_outcome
    ON bid_notice_license_limit_publications(outcome, bid_notice_id);

CREATE TABLE bid_notice_license_limit_current_industries (
    id BIGSERIAL PRIMARY KEY,
    bid_notice_id BIGINT NOT NULL,
    industry_key VARCHAR(530) NOT NULL,
    industry_id BIGINT,
    industry_code VARCHAR(20),
    industry_name VARCHAR(500) NOT NULL,
    mapped_to_master BOOLEAN NOT NULL,
    reference_status VARCHAR(30) NOT NULL,
    from_notice_api BOOLEAN NOT NULL,
    from_industry_master BOOLEAN NOT NULL,
    display_order INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_bn_license_current_publication
        FOREIGN KEY (bid_notice_id)
        REFERENCES bid_notice_license_limit_publications(bid_notice_id)
        ON DELETE CASCADE,
    CONSTRAINT fk_bn_license_current_industry
        FOREIGN KEY (industry_id) REFERENCES industries(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bn_license_current_key CHECK (btrim(industry_key) <> ''),
    CONSTRAINT chk_bn_license_current_code
        CHECK (industry_code IS NULL OR btrim(industry_code) <> ''),
    CONSTRAINT chk_bn_license_current_name CHECK (btrim(industry_name) <> ''),
    CONSTRAINT chk_bn_license_current_reference_status
        CHECK (reference_status IN ('ACTIVE', 'LEGACY_COMPATIBLE', 'UNMAPPED')),
    CONSTRAINT chk_bn_license_current_source
        CHECK (from_notice_api OR from_industry_master),
    CONSTRAINT chk_bn_license_current_mapping
        CHECK (mapped_to_master = (industry_id IS NOT NULL)),
    CONSTRAINT chk_bn_license_current_reference_mapping
        CHECK (
            (reference_status = 'ACTIVE' AND industry_id IS NOT NULL)
            OR (reference_status IN ('LEGACY_COMPATIBLE', 'UNMAPPED') AND industry_id IS NULL)
        ),
    CONSTRAINT chk_bn_license_current_display_order CHECK (display_order > 0),
    CONSTRAINT uq_bn_license_current_key UNIQUE (bid_notice_id, industry_key),
    CONSTRAINT uq_bn_license_current_display_order UNIQUE (bid_notice_id, display_order)
);

CREATE INDEX idx_bn_license_current_industry
    ON bid_notice_license_limit_current_industries(industry_id)
    WHERE industry_id IS NOT NULL;

CREATE INDEX idx_bn_license_current_code
    ON bid_notice_license_limit_current_industries(industry_code)
    WHERE industry_code IS NOT NULL;

-- 기존 상태 중 정상 수집을 확실히 증명할 수 있는 결과만 현재 publication으로 승격한다.
-- UNKNOWN/FETCH_FAILED와 boolean만으로는 성공 이력을 추론하지 않는다.
CREATE TEMP TABLE v76_region_publication_candidates ON COMMIT DROP AS
SELECT
    status.bid_notice_id,
    status.status AS outcome,
    status.collection_run_id,
    status.processed_at AS published_at
FROM bid_notice_enrichment_statuses status
JOIN nara_collection_runs status_run
  ON status_run.id = status.collection_run_id
 AND status_run.deleted_at IS NULL
WHERE status.enrichment_type = 'PARTICIPATION_REGION'
  AND status.deleted_at IS NULL
  AND status.status IN ('HAS_ROWS', 'NO_ROWS')
  AND status.collection_run_id IS NOT NULL
  AND status.processed_at IS NOT NULL
  AND (
      status.status = 'NO_ROWS'
      OR (
          EXISTS (
              SELECT 1
              FROM bid_notice_participation_regions item
              JOIN bid_notice_participation_region_source_payloads payload
                ON payload.id = item.source_payload_id
               AND payload.deleted_at IS NULL
               AND payload.collection_run_id = status.collection_run_id
               AND payload.collection_operation = 'PARTICIPATION_REGION'
              JOIN nara_source_payload_processing_jobs job
                ON job.id = payload.processing_job_id
               AND job.deleted_at IS NULL
               AND job.payload_type = 'PARTICIPATION_REGION'
               AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
               AND job.collection_run_id = status.collection_run_id
               AND job.collection_operation = 'PARTICIPATION_REGION'
              WHERE item.bid_notice_id = status.bid_notice_id
                AND item.deleted_at IS NULL
          )
          AND NOT EXISTS (
              SELECT 1
              FROM bid_notice_participation_regions newer_item
              JOIN bid_notice_participation_region_source_payloads newer_payload
                ON newer_payload.id = newer_item.source_payload_id
               AND newer_payload.deleted_at IS NULL
               AND newer_payload.collection_operation = 'PARTICIPATION_REGION'
              JOIN nara_collection_runs newer_run
                ON newer_run.id = newer_payload.collection_run_id
               AND newer_run.deleted_at IS NULL
              WHERE newer_item.bid_notice_id = status.bid_notice_id
                AND newer_item.deleted_at IS NULL
                AND ROW(newer_run.window_end, newer_run.window_start, newer_run.started_at, newer_run.id) >
                    ROW(status_run.window_end, status_run.window_start, status_run.started_at, status_run.id)
          )
      )
  );

UPDATE bid_notice_enrichment_statuses status
SET
    status = 'UNKNOWN',
    source_payload_id = NULL,
    error_message = COALESCE(status.error_message, 'V76 backfill: 정상 참가가능지역 결과를 검증하지 못했습니다.'),
    updated_at = CURRENT_TIMESTAMP
WHERE status.enrichment_type = 'PARTICIPATION_REGION'
  AND status.status = 'HAS_ROWS'
  AND status.deleted_at IS NULL
  AND NOT EXISTS (
      SELECT 1
      FROM v76_region_publication_candidates candidate
      WHERE candidate.bid_notice_id = status.bid_notice_id
        AND candidate.outcome = 'HAS_ROWS'
  );

INSERT INTO bid_notice_participation_region_publications (
    bid_notice_id,
    outcome,
    collection_run_id,
    published_at
)
SELECT
    bid_notice_id,
    outcome,
    collection_run_id,
    published_at
FROM v76_region_publication_candidates;

INSERT INTO bid_notice_participation_region_current_items (
    bid_notice_id,
    region_id,
    source_payload_id,
    raw_region_name,
    normalized_region_name,
    mapping_status,
    limit_sequence_no,
    display_order
)
SELECT
    candidate.bid_notice_id,
    item.region_id,
    item.source_payload_id,
    item.raw_region_name,
    item.normalized_region_name,
    item.mapping_status,
    item.limit_sequence_no,
    ROW_NUMBER() OVER (
        PARTITION BY candidate.bid_notice_id
        ORDER BY item.limit_sequence_no ASC NULLS LAST, item.raw_region_name ASC, item.id ASC
    )::INTEGER
FROM v76_region_publication_candidates candidate
JOIN bid_notice_participation_regions item
  ON item.bid_notice_id = candidate.bid_notice_id
 AND item.deleted_at IS NULL
JOIN bid_notice_participation_region_source_payloads payload
  ON payload.id = item.source_payload_id
 AND payload.deleted_at IS NULL
 AND payload.collection_run_id = candidate.collection_run_id
 AND payload.collection_operation = 'PARTICIPATION_REGION'
JOIN nara_source_payload_processing_jobs job
  ON job.id = payload.processing_job_id
 AND job.deleted_at IS NULL
 AND job.payload_type = 'PARTICIPATION_REGION'
 AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
 AND job.collection_run_id = candidate.collection_run_id
 AND job.collection_operation = 'PARTICIPATION_REGION'
WHERE candidate.outcome = 'HAS_ROWS';

-- WINDOW payload는 payload 자체의 공고 key가 비어 있을 수 있으므로 active group의 공고 key로 귀속한다.
-- 정상 row가 있으면 PARTIALLY_PROCESSED의 실패 evidence보다 HAS_ROWS를 우선한다.
CREATE TEMP TABLE v76_license_publication_candidates ON COMMIT DROP AS
SELECT
    status.bid_notice_id,
    status.status AS outcome,
    status.collection_run_id,
    chosen.source_payload_id,
    status.processed_at AS published_at
FROM bid_notice_enrichment_statuses status
LEFT JOIN LATERAL (
    SELECT payload.id AS source_payload_id
    FROM bid_notice_license_limit_source_payloads payload
    JOIN nara_source_payload_processing_jobs job
      ON job.id = payload.processing_job_id
     AND job.deleted_at IS NULL
     AND job.payload_type = 'LICENSE_LIMIT'
     AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
     AND job.collection_run_id = status.collection_run_id
     AND job.collection_operation = 'LICENSE_LIMIT'
    JOIN bid_notice_license_limit_groups group_row
      ON group_row.source_payload_id = payload.id
     AND group_row.bid_notice_id = status.bid_notice_id
     AND group_row.deleted_at IS NULL
    JOIN bid_notices notice
      ON notice.id = status.bid_notice_id
     AND notice.deleted_at IS NULL
     AND group_row.raw_bid_ntce_no = notice.bid_ntce_no
     AND group_row.raw_bid_ntce_ord = notice.bid_ntce_ord
    WHERE payload.deleted_at IS NULL
      AND payload.collection_run_id = status.collection_run_id
      AND payload.collection_operation = 'LICENSE_LIMIT'
      AND NOT EXISTS (
          SELECT 1
          FROM bid_notice_license_limit_groups invalid_group
          WHERE invalid_group.source_payload_id = payload.id
            AND invalid_group.bid_notice_id = status.bid_notice_id
            AND invalid_group.deleted_at IS NULL
            AND (
                NOT EXISTS (
                    SELECT 1
                    FROM bid_notice_license_limit_requirements requirement
                    WHERE requirement.group_id = invalid_group.id
                      AND requirement.source_payload_id = payload.id
                      AND requirement.deleted_at IS NULL
                )
                OR EXISTS (
                    SELECT 1
                    FROM bid_notice_license_limit_requirements requirement
                    WHERE requirement.group_id = invalid_group.id
                      AND requirement.source_payload_id IS DISTINCT FROM payload.id
                      AND requirement.deleted_at IS NULL
                )
            )
      )
    GROUP BY payload.id, payload.fetched_at
    ORDER BY payload.fetched_at DESC, payload.id DESC
    LIMIT 1
) chosen ON status.status = 'HAS_ROWS'
WHERE status.enrichment_type = 'LICENSE_LIMIT'
  AND status.deleted_at IS NULL
  AND status.status IN ('HAS_ROWS', 'NO_ROWS')
  AND status.collection_run_id IS NOT NULL
  AND status.processed_at IS NOT NULL
  AND (status.status = 'NO_ROWS' OR chosen.source_payload_id IS NOT NULL);

UPDATE bid_notice_enrichment_statuses status
SET
    status = 'UNKNOWN',
    source_payload_id = NULL,
    error_message = COALESCE(status.error_message, 'V76 backfill: 정상 면허제한 hierarchy를 검증하지 못했습니다.'),
    updated_at = CURRENT_TIMESTAMP
WHERE status.enrichment_type = 'LICENSE_LIMIT'
  AND status.status = 'HAS_ROWS'
  AND status.deleted_at IS NULL
  AND NOT EXISTS (
      SELECT 1
      FROM v76_license_publication_candidates candidate
      WHERE candidate.bid_notice_id = status.bid_notice_id
        AND candidate.outcome = 'HAS_ROWS'
  );

INSERT INTO bid_notice_license_limit_publications (
    bid_notice_id,
    outcome,
    collection_run_id,
    source_payload_id,
    published_at
)
SELECT
    bid_notice_id,
    outcome,
    collection_run_id,
    source_payload_id,
    published_at
FROM v76_license_publication_candidates;

-- 기존 공개 병합 규칙과 같은 key, 이름 우선순위, reference 우선순위, 안정 정렬을 사용한다.
WITH requirement_candidates AS (
    SELECT
        publication.bid_notice_id,
        CASE
            WHEN resolved.industry_code IS NOT NULL THEN 'code:' || resolved.industry_code
            ELSE 'name:' || btrim(resolved.industry_name)
        END AS industry_key,
        resolved.industry_id,
        resolved.industry_code,
        resolved.industry_name,
        resolved.industry_id IS NOT NULL AS mapped_to_master,
        CASE WHEN resolved.industry_id IS NOT NULL THEN 'ACTIVE' ELSE 'UNMAPPED' END AS reference_status,
        TRUE AS from_notice_api,
        FALSE AS from_industry_master,
        CASE WHEN resolved.active_name IS NOT NULL THEN 0 ELSE 2 END AS name_rank,
        group_row.group_no,
        requirement.sequence_no AS requirement_sequence_no,
        requirement.id AS requirement_id,
        0 AS source_rank,
        0 AS source_sequence_no,
        requirement.id AS source_id
    FROM bid_notice_license_limit_publications publication
    JOIN bid_notice_license_limit_groups group_row
      ON group_row.bid_notice_id = publication.bid_notice_id
     AND group_row.source_payload_id = publication.source_payload_id
     AND group_row.deleted_at IS NULL
    JOIN bid_notice_license_limit_requirements requirement
      ON requirement.group_id = group_row.id
     AND requirement.source_payload_id = publication.source_payload_id
     AND requirement.deleted_at IS NULL
    LEFT JOIN industries active_industry
      ON active_industry.id = requirement.required_industry_id
     AND active_industry.deleted_at IS NULL
     AND active_industry.is_active = TRUE
    CROSS JOIN LATERAL (
        SELECT
            active_industry.id AS industry_id,
            NULLIF(btrim(COALESCE(active_industry.code, requirement.parsed_license_code)), '') AS industry_code,
            NULLIF(btrim(active_industry.name), '') AS active_name,
            COALESCE(
                NULLIF(btrim(active_industry.name), ''),
                NULLIF(btrim(requirement.parsed_license_name), ''),
                NULLIF(btrim(requirement.raw_license_name), ''),
                NULLIF(btrim(COALESCE(active_industry.code, requirement.parsed_license_code)), '')
            ) AS industry_name
    ) resolved
    WHERE publication.outcome = 'HAS_ROWS'
      AND (resolved.industry_code IS NOT NULL OR resolved.industry_name IS NOT NULL)
),
allowed_candidates AS (
    SELECT
        publication.bid_notice_id,
        CASE
            WHEN resolved.industry_code IS NOT NULL THEN 'code:' || resolved.industry_code
            ELSE 'name:' || btrim(resolved.industry_name)
        END AS industry_key,
        resolved.industry_id,
        resolved.industry_code,
        resolved.industry_name,
        resolved.industry_id IS NOT NULL AS mapped_to_master,
        CASE WHEN resolved.industry_id IS NOT NULL THEN 'ACTIVE' ELSE 'UNMAPPED' END AS reference_status,
        TRUE AS from_notice_api,
        FALSE AS from_industry_master,
        CASE WHEN resolved.active_name IS NOT NULL THEN 0 ELSE 2 END AS name_rank,
        group_row.group_no,
        requirement.sequence_no AS requirement_sequence_no,
        requirement.id AS requirement_id,
        1 AS source_rank,
        0 AS source_sequence_no,
        allowed.id AS source_id
    FROM bid_notice_license_limit_publications publication
    JOIN bid_notice_license_limit_groups group_row
      ON group_row.bid_notice_id = publication.bid_notice_id
     AND group_row.source_payload_id = publication.source_payload_id
     AND group_row.deleted_at IS NULL
    JOIN bid_notice_license_limit_requirements requirement
      ON requirement.group_id = group_row.id
     AND requirement.source_payload_id = publication.source_payload_id
     AND requirement.deleted_at IS NULL
    JOIN bid_notice_license_limit_allowed_industries allowed
      ON allowed.requirement_id = requirement.id
     AND allowed.deleted_at IS NULL
    LEFT JOIN industries active_industry
      ON active_industry.id = allowed.industry_id
     AND active_industry.deleted_at IS NULL
     AND active_industry.is_active = TRUE
    CROSS JOIN LATERAL (
        SELECT
            active_industry.id AS industry_id,
            NULLIF(btrim(COALESCE(active_industry.code, allowed.parsed_industry_code)), '') AS industry_code,
            NULLIF(btrim(active_industry.name), '') AS active_name,
            COALESCE(
                NULLIF(btrim(active_industry.name), ''),
                NULLIF(btrim(allowed.parsed_industry_name), ''),
                NULLIF(btrim(allowed.raw_industry_name), ''),
                NULLIF(btrim(COALESCE(active_industry.code, allowed.parsed_industry_code)), '')
            ) AS industry_name
    ) resolved
    WHERE publication.outcome = 'HAS_ROWS'
      AND (resolved.industry_code IS NOT NULL OR resolved.industry_name IS NOT NULL)
),
snapshot_candidates AS (
    SELECT
        publication.bid_notice_id,
        'code:' || inclusion_relation.included_industry_code AS industry_key,
        active_industry.id AS industry_id,
        inclusion_relation.included_industry_code AS industry_code,
        COALESCE(active_industry.name, inclusion_relation.included_industry_name) AS industry_name,
        active_industry.id IS NOT NULL AS mapped_to_master,
        CASE WHEN active_industry.id IS NOT NULL THEN 'ACTIVE' ELSE 'LEGACY_COMPATIBLE' END AS reference_status,
        FALSE AS from_notice_api,
        TRUE AS from_industry_master,
        CASE WHEN active_industry.name IS NOT NULL THEN 0 ELSE 1 END AS name_rank,
        group_row.group_no,
        requirement.sequence_no AS requirement_sequence_no,
        requirement.id AS requirement_id,
        2 AS source_rank,
        inclusion_relation.sequence_no AS source_sequence_no,
        inclusion_relation.id AS source_id
    FROM bid_notice_license_limit_publications publication
    JOIN bid_notice_license_limit_groups group_row
      ON group_row.bid_notice_id = publication.bid_notice_id
     AND group_row.source_payload_id = publication.source_payload_id
     AND group_row.deleted_at IS NULL
    JOIN bid_notice_license_limit_requirements requirement
      ON requirement.group_id = group_row.id
     AND requirement.source_payload_id = publication.source_payload_id
     AND requirement.deleted_at IS NULL
    JOIN bid_notice_license_limit_inclusion_snapshots snapshot
      ON snapshot.requirement_id = requirement.id
     AND snapshot.deleted_at IS NULL
    JOIN industry_inclusion_relations inclusion_relation
      ON inclusion_relation.id = snapshot.industry_inclusion_relation_id
     AND inclusion_relation.deleted_at IS NULL
    LEFT JOIN industries active_industry
      ON active_industry.code = inclusion_relation.included_industry_code
     AND active_industry.deleted_at IS NULL
     AND active_industry.is_active = TRUE
    WHERE publication.outcome = 'HAS_ROWS'
),
all_candidates AS (
    SELECT * FROM requirement_candidates
    UNION ALL
    SELECT * FROM allowed_candidates
    UNION ALL
    SELECT * FROM snapshot_candidates
),
ranked_candidates AS (
    SELECT
        candidate.*,
        CASE candidate.reference_status
            WHEN 'ACTIVE' THEN 0
            WHEN 'LEGACY_COMPATIBLE' THEN 1
            ELSE 2
        END AS reference_rank,
        ROW_NUMBER() OVER (
            PARTITION BY candidate.bid_notice_id, candidate.industry_key
            ORDER BY
                candidate.name_rank,
                candidate.group_no,
                candidate.requirement_sequence_no,
                candidate.requirement_id,
                candidate.source_rank,
                candidate.source_sequence_no,
                candidate.source_id
        ) AS name_choice,
        ROW_NUMBER() OVER (
            PARTITION BY candidate.bid_notice_id, candidate.industry_key
            ORDER BY
                candidate.group_no,
                candidate.requirement_sequence_no,
                candidate.requirement_id,
                candidate.source_rank,
                candidate.source_sequence_no,
                candidate.source_id
        ) AS order_choice
    FROM all_candidates candidate
),
merged_candidates AS (
    SELECT
        bid_notice_id,
        industry_key,
        (ARRAY_AGG(industry_id ORDER BY reference_rank, group_no, requirement_sequence_no, requirement_id, source_rank, source_sequence_no, source_id)
            FILTER (WHERE industry_id IS NOT NULL))[1] AS industry_id,
        MAX(industry_code) FILTER (WHERE name_choice = 1) AS industry_code,
        MAX(industry_name) FILTER (WHERE name_choice = 1) AS industry_name,
        BOOL_OR(mapped_to_master) AS mapped_to_master,
        CASE MIN(reference_rank)
            WHEN 0 THEN 'ACTIVE'
            WHEN 1 THEN 'LEGACY_COMPATIBLE'
            ELSE 'UNMAPPED'
        END AS reference_status,
        BOOL_OR(from_notice_api) AS from_notice_api,
        BOOL_OR(from_industry_master) AS from_industry_master,
        MAX(group_no) FILTER (WHERE order_choice = 1) AS group_no,
        MAX(requirement_sequence_no) FILTER (WHERE order_choice = 1) AS requirement_sequence_no,
        MAX(requirement_id) FILTER (WHERE order_choice = 1) AS requirement_id,
        MAX(source_rank) FILTER (WHERE order_choice = 1) AS source_rank,
        MAX(source_sequence_no) FILTER (WHERE order_choice = 1) AS source_sequence_no,
        MAX(source_id) FILTER (WHERE order_choice = 1) AS source_id
    FROM ranked_candidates
    GROUP BY bid_notice_id, industry_key
),
ordered_industries AS (
    SELECT
        merged.*,
        ROW_NUMBER() OVER (
            PARTITION BY merged.bid_notice_id
            ORDER BY
                merged.group_no,
                merged.requirement_sequence_no,
                merged.requirement_id,
                merged.source_rank,
                merged.source_sequence_no,
                merged.source_id,
                merged.industry_key
        )::INTEGER AS display_order
    FROM merged_candidates merged
)
INSERT INTO bid_notice_license_limit_current_industries (
    bid_notice_id,
    industry_key,
    industry_id,
    industry_code,
    industry_name,
    mapped_to_master,
    reference_status,
    from_notice_api,
    from_industry_master,
    display_order
)
SELECT
    bid_notice_id,
    industry_key,
    industry_id,
    industry_code,
    industry_name,
    mapped_to_master,
    reference_status,
    from_notice_api,
    from_industry_master,
    display_order
FROM ordered_industries;

-- 후보로 선택됐지만 공개할 수 있는 업종 fact가 하나도 없으면 성공으로 추론하지 않는다.
UPDATE bid_notice_enrichment_statuses status
SET
    status = 'UNKNOWN',
    source_payload_id = NULL,
    error_message = COALESCE(status.error_message, 'V76 backfill: 공개 가능한 면허제한 업종을 구성하지 못했습니다.'),
    updated_at = CURRENT_TIMESTAMP
WHERE status.enrichment_type = 'LICENSE_LIMIT'
  AND status.status = 'HAS_ROWS'
  AND status.deleted_at IS NULL
  AND EXISTS (
      SELECT 1
      FROM bid_notice_license_limit_publications publication
      WHERE publication.bid_notice_id = status.bid_notice_id
        AND publication.outcome = 'HAS_ROWS'
        AND NOT EXISTS (
            SELECT 1
            FROM bid_notice_license_limit_current_industries item
            WHERE item.bid_notice_id = publication.bid_notice_id
        )
  );

DELETE FROM bid_notice_license_limit_publications publication
WHERE publication.outcome = 'HAS_ROWS'
  AND NOT EXISTS (
      SELECT 1
      FROM bid_notice_license_limit_current_industries item
      WHERE item.bid_notice_id = publication.bid_notice_id
  );

-- PostgreSQL MD5와 runtime SHA-256을 섞지 않는다. 기존 행은 첫 업종 관계 재계산 때
-- current whole set과 함께 runtime과 같은 SHA-256 fingerprint를 확정한다.

-- 공식 publication이 있으면 그 outcome이 boolean의 유일한 근거다.
-- publication이 없을 때 non-null false는 성공 이력 없는 호환 placeholder다.
UPDATE bid_notices notice
SET is_local_restricted = EXISTS (
    SELECT 1
    FROM bid_notice_participation_region_publications publication
    WHERE publication.bid_notice_id = notice.id
      AND publication.outcome = 'HAS_ROWS'
);

UPDATE bid_notices notice
SET is_industry_restricted = EXISTS (
    SELECT 1
    FROM bid_notice_license_limit_publications publication
    WHERE publication.bid_notice_id = notice.id
      AND publication.outcome = 'HAS_ROWS'
);
