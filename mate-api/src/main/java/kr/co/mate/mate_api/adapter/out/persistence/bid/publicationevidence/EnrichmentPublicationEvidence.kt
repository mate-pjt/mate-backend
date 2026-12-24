package kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence

/** 업종·지역 수집의 공고별 현재 상태를 공개 근거로 읽는다. */
internal val ENRICHMENT_PUBLICATION_EVIDENCE =
    PublicationEvidenceSql(
        supportingCtes = null,
        candidates =
            """
            -- 업종·지역의 현재 상태가 같은 수집 실행의 공고와 종료된 작업을 모두 가리킬 때만 사용한다.
            SELECT
                status.bid_notice_id,
                status.enrichment_type,
                status.processed_at,
                CASE status.status WHEN 'FETCH_FAILED' THEN 'FAILED' ELSE status.status END,
                'ENRICHMENT_STATUS',
                status.collection_run_id,
                10,
                status.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = requested.operation
            JOIN bid_notice_enrichment_statuses status
              ON status.collection_run_id = requested.collection_run_id
             AND status.enrichment_type = requested.operation
            JOIN nara_collection_run_notices run_notice
              ON run_notice.collection_run_id = status.collection_run_id
             AND run_notice.bid_notice_id = status.bid_notice_id
             AND run_notice.deleted_at IS NULL
            JOIN bid_notices notice
              ON notice.id = status.bid_notice_id
             AND notice.deleted_at IS NULL
            WHERE requested.operation IN ('LICENSE_LIMIT', 'PARTICIPATION_REGION')
              AND status.status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED', 'UNKNOWN')
              AND status.processed_at IS NOT NULL
              AND status.deleted_at IS NULL
            """.trimIndent(),
    )
