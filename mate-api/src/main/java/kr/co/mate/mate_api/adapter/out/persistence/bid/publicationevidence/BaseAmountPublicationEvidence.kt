package kr.co.mate.mate_api.adapter.out.persistence.bid.publicationevidence

/** 기초금액의 자동 단건·수동 단건·기간 묶음 수집 기록을 공개 근거로 읽는다. */
internal val BASE_AMOUNT_PUBLICATION_EVIDENCE =
    PublicationEvidenceSql(
        supportingCtes =
            """
            window_job_evidence AS (
                -- 기간 단위 원문은 업무 유형별 모든 원문 처리가 끝났는지와 정상·실패 건수를 한 번에 계산한다.
                SELECT
                    payload.collection_run_id,
                    payload.business_type,
                    COUNT(*) AS job_count,
                    COUNT(*) FILTER (
                        WHERE job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
                          AND job.processed_at IS NOT NULL
                    ) AS terminal_job_count,
                    COUNT(*) FILTER (WHERE job.status = 'PROCESSED' AND job.processed_at IS NOT NULL) AS processed_job_count,
                    COUNT(*) FILTER (WHERE job.status = 'FAILED' AND job.processed_at IS NOT NULL) AS failed_job_count
                FROM requested
                JOIN bid_notice_base_amount_source_payloads payload
                  ON payload.collection_run_id = requested.collection_run_id
                 AND requested.operation = 'BASE_AMOUNT'
                JOIN nara_source_payload_processing_jobs job
                  ON job.id = payload.processing_job_id
                 AND job.payload_type = 'BASE_AMOUNT'
                 AND job.collection_run_id = payload.collection_run_id
                 AND job.collection_operation = 'BASE_AMOUNT'
                 AND job.business_type = payload.business_type
                 AND job.deleted_at IS NULL
                WHERE payload.request_scope = 'WINDOW'
                  AND payload.collection_operation = 'BASE_AMOUNT'
                  AND payload.source_operation = 'BASE_AMOUNT'
                  AND payload.deleted_at IS NULL
                GROUP BY payload.collection_run_id, payload.business_type
            ),
            window_notices AS (
                -- 공고 목록과 함께 돈 실행은 그 실행의 공고 전체를, 기초금액만 받은 실행은 처리가 끝난 원문이 실제 값을 저장한 공고를 대상으로 한다.
                -- 기초금액만 받은 실행에서 값이 없는 공고는 0건으로 단정하지 않고 공고별 재확인에 맡긴다.
                SELECT run_notice.collection_run_id, run_notice.bid_notice_id
                FROM requested
                JOIN nara_collection_run_notices run_notice
                  ON run_notice.collection_run_id = requested.collection_run_id
                 AND run_notice.deleted_at IS NULL
                WHERE requested.operation = 'BASE_AMOUNT'

                UNION

                SELECT payload.collection_run_id, value.bid_notice_id
                FROM requested
                JOIN bid_notice_base_amount_source_payloads payload
                  ON payload.collection_run_id = requested.collection_run_id
                 AND payload.request_scope = 'WINDOW'
                 AND payload.deleted_at IS NULL
                JOIN nara_source_payload_processing_jobs job
                  ON job.id = payload.processing_job_id
                 AND job.payload_type = 'BASE_AMOUNT'
                 AND job.collection_run_id = payload.collection_run_id
                 AND job.collection_operation = 'BASE_AMOUNT'
                 AND job.business_type = payload.business_type
                 AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
                 AND job.processed_at IS NOT NULL
                 AND job.deleted_at IS NULL
                JOIN bid_notice_base_amounts value
                  ON value.source_payload_id = payload.id
                 AND value.deleted_at IS NULL
                WHERE requested.operation = 'BASE_AMOUNT'
            )
            """.trimIndent(),
        candidates =
            """
            -- 자동 기초금액 단건 수집은 공고별 요청, 받은 원문, 처리 완료 기록의 수집 실행·업무 유형·공고가 모두 같아야 한다.
            SELECT
                target.bid_notice_id,
                'BASE_AMOUNT',
                job.processed_at,
                CASE
                    WHEN job.status = 'FAILED' THEN 'FAILED'
                    WHEN EXISTS (
                        SELECT 1
                        FROM bid_notice_base_amounts value
                        WHERE value.bid_notice_id = target.bid_notice_id
                          AND value.source_payload_id = payload.id
                          AND value.deleted_at IS NULL
                    ) THEN 'HAS_ROWS'
                    WHEN job.status = 'PROCESSED' AND job.item_count = 0 THEN 'NO_ROWS'
                    ELSE 'UNKNOWN'
                END,
                'BASE_AMOUNT_TARGET',
                target.collection_run_id,
                30,
                target.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'BASE_AMOUNT'
            JOIN bid_notice_base_amount_collection_run_targets target
              ON target.collection_run_id = requested.collection_run_id
            JOIN bid_notice_base_amount_source_payloads payload
              ON payload.id = target.source_payload_id
             AND payload.collection_run_id = target.collection_run_id
             AND payload.target_bid_notice_id = target.bid_notice_id
             AND payload.business_type = target.business_type
             AND payload.collection_operation = 'BASE_AMOUNT'
             AND payload.source_operation = 'BASE_AMOUNT'
             AND payload.request_scope = 'BID_NOTICE'
             AND payload.manual_collection_request_id IS NULL
             AND payload.deleted_at IS NULL
            JOIN nara_source_payload_processing_jobs job
              ON job.id = payload.processing_job_id
             AND job.collection_run_id = target.collection_run_id
             AND job.collection_operation = 'BASE_AMOUNT'
             AND job.payload_type = 'BASE_AMOUNT'
             AND job.business_type = target.business_type
             AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED', 'FAILED')
             AND job.processed_at IS NOT NULL
             AND job.deleted_at IS NULL
            JOIN bid_notices notice
              ON notice.id = target.bid_notice_id
             AND notice.deleted_at IS NULL
            WHERE requested.operation = 'BASE_AMOUNT'
              AND target.target_type = 'BASE_AMOUNT'
              AND target.source_payload_id IS NOT NULL
              AND target.external_failure_event_id IS NULL

            UNION ALL

            -- 자동 기초금액 외부 요청 실패는 공고별 요청과 실패 기록이 같은 요청인지 확인하고, 처리 기록이 있으면 함께 확인한다.
            SELECT
                target.bid_notice_id,
                'BASE_AMOUNT',
                failure.failed_at,
                'FAILED',
                'BASE_AMOUNT_TARGET',
                target.collection_run_id,
                31,
                target.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'BASE_AMOUNT'
            JOIN bid_notice_base_amount_collection_run_targets target
              ON target.collection_run_id = requested.collection_run_id
            JOIN bid_notice_base_amount_collection_failure_events failure
              ON failure.id = target.external_failure_event_id
             AND failure.collection_run_id = target.collection_run_id
             AND failure.bid_notice_id = target.bid_notice_id
             AND failure.target_type = target.target_type
             AND failure.request_key = target.request_key
            LEFT JOIN nara_source_payload_processing_jobs failure_job
              ON failure_job.id = failure.processing_job_id
            JOIN bid_notices notice
              ON notice.id = target.bid_notice_id
             AND notice.deleted_at IS NULL
            WHERE requested.operation = 'BASE_AMOUNT'
              AND target.target_type = 'BASE_AMOUNT'
              AND target.source_payload_id IS NULL
              AND target.external_failure_event_id IS NOT NULL
              AND (
                  (failure.failure_source = 'NARA_CALL' AND failure.processing_job_id IS NULL)
                  OR (
                      failure.failure_source = 'SOURCE_PAYLOAD_JOB'
                      AND failure_job.payload_type = 'BASE_AMOUNT'
                      AND failure_job.collection_run_id = target.collection_run_id
                      AND failure_job.collection_operation = 'BASE_AMOUNT'
                      AND failure_job.business_type = target.business_type
                      AND failure_job.status = 'FAILED'
                      AND failure_job.processed_at IS NOT NULL
                      AND failure_job.deleted_at IS NULL
                  )
              )

            UNION ALL

            -- 수동 기초금액의 성공·0건 결과는 요청과 그 요청이 만든 원문 및 정상 처리 완료 기록을 연결한다.
            SELECT
                request.bid_notice_id,
                'BASE_AMOUNT',
                GREATEST(request.completed_at, job.processed_at),
                CASE request.status WHEN 'SUCCEEDED' THEN 'HAS_ROWS' ELSE 'NO_ROWS' END,
                'BASE_AMOUNT_TARGET',
                request.collection_run_id,
                32,
                request.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'BASE_AMOUNT'
            JOIN bid_notice_base_amount_manual_collection_requests request
              ON request.collection_run_id = requested.collection_run_id
            JOIN nara_source_payload_processing_jobs job
              ON job.id = request.processing_job_id
             AND job.collection_run_id = request.collection_run_id
             AND job.collection_operation = 'BASE_AMOUNT'
             AND job.payload_type = 'BASE_AMOUNT'
             AND job.business_type = request.business_type
             AND job.status IN ('PROCESSED', 'PARTIALLY_PROCESSED')
             AND job.processed_at IS NOT NULL
             AND job.deleted_at IS NULL
            JOIN bid_notice_base_amount_source_payloads payload
              ON payload.processing_job_id = job.id
             AND payload.manual_collection_request_id = request.id
             AND payload.collection_run_id = request.collection_run_id
             AND payload.target_bid_notice_id = request.bid_notice_id
             AND payload.business_type = request.business_type
             AND payload.collection_operation = 'BASE_AMOUNT'
             AND payload.source_operation = 'BASE_AMOUNT'
             AND payload.request_scope = 'BID_NOTICE'
             AND payload.deleted_at IS NULL
            JOIN bid_notices notice
              ON notice.id = request.bid_notice_id
             AND notice.deleted_at IS NULL
            WHERE requested.operation = 'BASE_AMOUNT'
              AND request.target_type = 'BASE_AMOUNT'
              AND request.status IN ('SUCCEEDED', 'NO_DATA')
              AND request.completed_at IS NOT NULL

            UNION ALL

            -- 수동 기초금액 실패는 요청 상태와 별도로 같은 요청의 공고별 실패 기록을 요구한다.
            -- 원문 처리 실패 기록은 처리 상태가 바뀌기 전에 저장되므로 같은 원문 처리인지 확인하되 이미 종료됐을 필요는 없다.
            SELECT
                request.bid_notice_id,
                'BASE_AMOUNT',
                failure.failed_at,
                'FAILED',
                'BASE_AMOUNT_TARGET',
                request.collection_run_id,
                33,
                request.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'BASE_AMOUNT'
            JOIN bid_notice_base_amount_manual_collection_requests request
              ON request.collection_run_id = requested.collection_run_id
            JOIN bid_notice_base_amount_collection_failure_events failure
              ON failure.request_key = request.request_key
             AND failure.collection_run_id = request.collection_run_id
             AND failure.bid_notice_id = request.bid_notice_id
             AND failure.target_type = request.target_type
            LEFT JOIN nara_source_payload_processing_jobs failure_job
              ON failure_job.id = request.processing_job_id
             AND failure_job.id = failure.processing_job_id
            JOIN bid_notices notice
              ON notice.id = request.bid_notice_id
             AND notice.deleted_at IS NULL
            WHERE requested.operation = 'BASE_AMOUNT'
              AND request.target_type = 'BASE_AMOUNT'
              AND request.status = 'FAILED'
              AND request.completed_at IS NOT NULL
              AND (
                  (failure.failure_source = 'NARA_CALL' AND failure.processing_job_id IS NULL)
                  OR (
                      failure.failure_source = 'SOURCE_PAYLOAD_JOB'
                      AND failure_job.payload_type = 'BASE_AMOUNT'
                      AND failure_job.collection_run_id = request.collection_run_id
                      AND failure_job.collection_operation = 'BASE_AMOUNT'
                      AND failure_job.business_type = request.business_type
                      AND failure_job.deleted_at IS NULL
                  )
              )

            UNION ALL

            -- 기간 단위 결과는 수집 대상 공고와 업무 유형별로 처리가 끝난 실제 원문 전체를 함께 사용한다.
            SELECT
                window_notice.bid_notice_id,
                'BASE_AMOUNT',
                operation.completed_at,
                CASE
                    WHEN EXISTS (
                        SELECT 1
                        FROM bid_notice_base_amounts value
                        JOIN bid_notice_base_amount_source_payloads value_payload
                          ON value_payload.id = value.source_payload_id
                         AND value_payload.deleted_at IS NULL
                         AND value_payload.request_scope = 'WINDOW'
                         AND value_payload.collection_run_id = window_notice.collection_run_id
                         AND value_payload.business_type = notice.bid_type
                        WHERE value.bid_notice_id = window_notice.bid_notice_id
                          AND value.deleted_at IS NULL
                    ) THEN 'HAS_ROWS'
                    WHEN operation.status = 'COMPLETED'
                     AND window_jobs.processed_job_count = window_jobs.job_count THEN 'NO_ROWS'
                    WHEN operation.status = 'FAILED'
                     AND window_jobs.failed_job_count = window_jobs.job_count THEN 'FAILED'
                    ELSE 'UNKNOWN'
                END,
                'SOURCE_PAYLOAD_JOB',
                window_notice.collection_run_id,
                34,
                operation.id
            FROM requested
            JOIN terminal_operation operation
              ON operation.collection_run_id = requested.collection_run_id
             AND operation.operation = 'BASE_AMOUNT'
            JOIN window_notices window_notice
              ON window_notice.collection_run_id = requested.collection_run_id
            JOIN bid_notices notice
              ON notice.id = window_notice.bid_notice_id
             AND notice.deleted_at IS NULL
            JOIN window_job_evidence window_jobs
              ON window_jobs.collection_run_id = window_notice.collection_run_id
             AND window_jobs.business_type = notice.bid_type
            WHERE requested.operation = 'BASE_AMOUNT'
              AND window_jobs.job_count > 0
              AND window_jobs.terminal_job_count = window_jobs.job_count
            """.trimIndent(),
    )
