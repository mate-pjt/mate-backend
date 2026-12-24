package kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence

/** 구매품목 수집 대상과 그 대상에 연결된 원문 처리 기록을 공개 근거로 읽는다. */
internal val PURCHASE_ITEM_PUBLICATION_EVIDENCE =
    PublicationEvidenceSql(
        supportingCtes =
            """
            purchase_target_jobs AS (
                -- 공고별 요청에 연결된 원문 수와 그중 수집 실행·업무 유형·원문 종류·처리 완료가 모두 맞는 수를 따로 센다.
                -- 공고 1건씩 받은 원문은 그 대상을 직접 가리키고, 기간 묶음 원문은 여러 공고가 함께 쓰므로 대상을 가리키지 않는다.
                SELECT
                    target.id AS target_id,
                    COUNT(*) AS payload_count,
                    COUNT(*) FILTER (
                        WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
                          AND job.processed_at IS NOT NULL
                          AND job.deleted_at IS NULL
                          AND job.payload_type = 'PURCHASE_ITEM'
                          AND job.collection_run_id = target.collection_run_id
                          AND job.collection_operation = 'PURCHASE_ITEM'
                          AND job.business_type = target.business_type
                          AND payload.deleted_at IS NULL
                          AND payload.collection_run_id = target.collection_run_id
                          AND payload.collection_operation = 'PURCHASE_ITEM'
                          AND payload.business_type = target.business_type
                          AND (
                              payload.collection_target_id = target.id
                              OR (payload.query_type = 'REGISTERED_AT' AND target.expected_direct_payload_count IS NULL)
                          )
                    ) AS terminal_payload_count,
                    COUNT(*) FILTER (
                        WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
                          AND job.processed_at IS NOT NULL
                          AND job.deleted_at IS NULL
                          AND job.payload_type = 'PURCHASE_ITEM'
                          AND job.collection_run_id = target.collection_run_id
                          AND job.collection_operation = 'PURCHASE_ITEM'
                          AND job.business_type = target.business_type
                          AND payload.deleted_at IS NULL
                          AND payload.collection_run_id = target.collection_run_id
                          AND payload.collection_operation = 'PURCHASE_ITEM'
                          AND payload.business_type = target.business_type
                          AND (
                              payload.collection_target_id = target.id
                              OR (payload.query_type = 'REGISTERED_AT' AND target.expected_direct_payload_count IS NULL)
                          )
                    ) AS successful_terminal_payload_count,
                    MAX(job.processed_at) AS last_job_processed_at
                FROM requested
                JOIN bid_notice_purchase_item_collection_targets target
                  ON target.collection_run_id = requested.collection_run_id
                 AND requested.operation = 'PURCHASE_ITEM'
                JOIN bid_notice_purchase_item_target_payloads target_payload
                  ON target_payload.target_id = target.id
                JOIN bid_notice_purchase_item_source_payloads payload
                  ON payload.id = target_payload.source_payload_id
                JOIN nara_source_payload_processing_jobs job
                  ON job.id = payload.processing_job_id
                GROUP BY target.id
            )
            """.trimIndent(),
        candidates =
            """
            -- 구매품목 외부 요청 실패는 공고별 수집 요청이 직접 참조하는 같은 요청의 실패 기록이 있어야 한다.
            SELECT
                target.bid_notice_id,
                'PURCHASE_ITEM',
                failure.failed_at,
                'FAILED',
                'PURCHASE_ITEM_TARGET',
                target.collection_run_id,
                20,
                target.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'PURCHASE_ITEM'
            JOIN bid_notice_purchase_item_collection_targets target
              ON target.collection_run_id = requested.collection_run_id
            JOIN bid_notice_purchase_item_collection_failure_events failure
              ON failure.id = target.external_failure_event_id
             AND failure.target_id = target.id
             AND failure.direct_request_key = target.direct_request_key
            JOIN bid_notices notice
              ON notice.id = target.bid_notice_id
             AND notice.deleted_at IS NULL
             AND notice.bid_type = target.business_type
            WHERE requested.operation = 'PURCHASE_ITEM'
              AND target.outcome = 'EXTERNAL_FAILED'
              AND target.resolved_at IS NOT NULL

            UNION ALL

            -- 구매품목 적용 완료는 현재 결과와 연결된 모든 원문의 정상 처리 완료 기록이 일치해야 한다.
            -- 기간 묶음으로 끝난 대상은 예상 원문 수가 없으므로 연결된 원문이 모두 끝났는지만 확인한다.
            SELECT
                target.bid_notice_id,
                'PURCHASE_ITEM',
                GREATEST(target.resolved_at, section.last_attempted_at, target_jobs.last_job_processed_at),
                CASE section.status WHEN 'FETCH_FAILED' THEN 'FAILED' ELSE section.status END,
                'PURCHASE_ITEM_TARGET',
                target.collection_run_id,
                21,
                target.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'PURCHASE_ITEM'
            JOIN bid_notice_purchase_item_collection_targets target
              ON target.collection_run_id = requested.collection_run_id
            JOIN purchase_target_jobs target_jobs
              ON target_jobs.target_id = target.id
            JOIN bid_notice_purchase_item_section_states section
              ON section.bid_notice_id = target.bid_notice_id
             AND section.applied_target_id = target.id
             AND section.collection_run_id = target.collection_run_id
            JOIN bid_notices notice
              ON notice.id = target.bid_notice_id
             AND notice.deleted_at IS NULL
             AND notice.bid_type = target.business_type
            WHERE requested.operation = 'PURCHASE_ITEM'
              AND target.outcome = 'SOURCE_RECEIVED'
              AND target.resolved_at IS NOT NULL
              AND target.apply_result = 'APPLIED'
              AND section.status IN ('HAS_ROWS', 'NO_ROWS', 'FETCH_FAILED')
              AND section.last_attempted_at IS NOT NULL
              AND target_jobs.payload_count = COALESCE(target.expected_direct_payload_count, target_jobs.payload_count)
              AND target_jobs.successful_terminal_payload_count = target_jobs.payload_count

            UNION ALL

            -- 이전 결과를 유지한 처리 실패는 연결된 모든 원문에 실제 처리 완료 기록이 있을 때만 확정한다.
            SELECT
                target.bid_notice_id,
                'PURCHASE_ITEM',
                GREATEST(target.resolved_at, target.updated_at, target_jobs.last_job_processed_at),
                'FAILED',
                'PURCHASE_ITEM_TARGET',
                target.collection_run_id,
                22,
                target.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'PURCHASE_ITEM'
            JOIN bid_notice_purchase_item_collection_targets target
              ON target.collection_run_id = requested.collection_run_id
            JOIN purchase_target_jobs target_jobs
              ON target_jobs.target_id = target.id
            JOIN bid_notices notice
              ON notice.id = target.bid_notice_id
             AND notice.deleted_at IS NULL
             AND notice.bid_type = target.business_type
            WHERE requested.operation = 'PURCHASE_ITEM'
              AND target.outcome = 'SOURCE_RECEIVED'
              AND target.resolved_at IS NOT NULL
              AND target.apply_result = 'FAILED_RETAINED'
              AND target_jobs.payload_count = COALESCE(target.expected_direct_payload_count, target_jobs.payload_count)
              AND target_jobs.terminal_payload_count = target_jobs.payload_count
            """.trimIndent(),
    )
