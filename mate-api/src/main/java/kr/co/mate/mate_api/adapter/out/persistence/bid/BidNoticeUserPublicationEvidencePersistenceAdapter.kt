package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationEvidenceReadPort
import kr.co.mate.mate_api.application.port.out.bid.publication.BidNoticeUserPublicationFact
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 수집 실행, 공고별 수집 대상, 원문 처리 기록이 실제로 연결됐는지 확인해 공개 판단에 쓸 수 있는 기록만 읽는다. */
@Repository
class BidNoticeUserPublicationEvidencePersistenceAdapter(
    private val dsl: DSLContext,
) : BidNoticeUserPublicationEvidenceReadPort {
    /**
     * 요청한 수집 종류에 맞는 원본 기록들을 연결해 공고별로 가장 먼저 끝난 실제 수집 기록을 반환한다.
     *
     * 데이터베이스에서 수집 실행, 작업, 공고, 원문이 실제로 이어지는지 확인하고 검증이 끝난 결과만 다음 단계에 전달한다.
     *
     * @param collectionRunId 확인할 원본 기록이 속한 활성 수집 실행 ID
     * @param operation 실제 시도 완료 기록을 조회할 수집 종류
     * @return 공고와 필수 항목별 가장 이른 검증 사실, 지원하지 않거나 근거가 없으면 빈 목록
     */
    override fun findFacts(
        collectionRunId: Long,
        operation: NaraCollectionRunOperation,
    ): List<BidNoticeUserPublicationFact> {
        if (operation !in PUBLICATION_OPERATIONS) return emptyList()

        return dsl
            .resultQuery(EVIDENCE_SQL, collectionRunId, operation.name)
            .fetch(::toFact)
    }

    /** 데이터베이스의 문자열 상태와 필수 ID를 공개 여부 판단에 사용하는 값으로 변환한다. */
    private fun toFact(record: Record): BidNoticeUserPublicationFact =
        BidNoticeUserPublicationFact(
            bidNoticeId = required(record.get("bid_notice_id", Long::class.java), "공개 근거의 공고 ID가 없습니다."),
            requirementType = enumValue(record, "requirement_type", "공개 요구사항"),
            outcome = enumValue(record, "outcome", "공개 시도 결과"),
            evidenceKind = enumValue(record, "evidence_kind", "공개 원본 근거"),
            evidenceCollectionRunId =
                required(record.get("collection_run_id", Long::class.java), "공개 근거의 수집 실행 ID가 없습니다."),
            sourceAttemptedAt =
                required(record.get("attempted_at", OffsetDateTime::class.java), "공개 근거의 terminal 시각이 없습니다."),
        )

    /** 데이터베이스 필수값이 빠졌다면 수집 기록을 신뢰할 수 없으므로 공개 여부를 반영하기 전에 중단한다. */
    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    /** 저장된 상태 문자열을 지원하지 않으면 임의로 뜻을 추측하지 않고 중단한다. */
    private inline fun <reified T : Enum<T>> enumValue(
        record: Record,
        fieldName: String,
        label: String,
    ): T {
        val value = required(record.get(fieldName, String::class.java), "$label 값이 없습니다.")
        return enumValues<T>().firstOrNull { it.name == value }
            ?: persistenceError("$label 값이 올바르지 않습니다. value=$value")
    }

    /** 조회 결과에 필수값이 없거나 허용하지 않는 상태가 있으면 내부 저장 오류로 보고한다. */
    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)

    private companion object {
        val PUBLICATION_OPERATIONS =
            setOf(
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
                NaraCollectionRunOperation.BASE_AMOUNT,
                NaraCollectionRunOperation.PURCHASE_ITEM,
            )

        /**
         * 각 조회문은 원본 행의 존재뿐 아니라 같은 수집 실행, 작업, 공고를 가리키는지와 실제 종료 시각까지 함께 확인한다.
         * 마지막 순위는 시도 시각 뒤에 근거 종류·원본 종류·원본 ID를 사용해 같은 시각에도 한 행을 안정적으로 선택한다.
         */
        const val EVIDENCE_SQL =
            """
            WITH requested AS (
                SELECT ?::bigint AS collection_run_id, ?::varchar AS operation
            ),
            terminal_operation AS (
                SELECT operation.collection_run_id, operation.operation, operation.status, operation.completed_at, operation.id
                FROM requested
                JOIN nara_collection_runs collection_run
                  ON collection_run.id = requested.collection_run_id
                 AND collection_run.deleted_at IS NULL
                JOIN nara_collection_run_operations operation
                  ON operation.collection_run_id = collection_run.id
                 AND operation.operation = requested.operation
                 AND operation.status IN ('COMPLETED', 'PARTIALLY_FAILED', 'FAILED')
                 AND operation.completed_at IS NOT NULL
                 AND operation.deleted_at IS NULL
            ),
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
            ),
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
                -- 공고 목록과 함께 돈 실행은 그 실행의 공고 전체를, 기초금액만 받은 실행은 실제 값이 저장된 공고를 대상으로 한다.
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
                JOIN bid_notice_base_amounts value
                  ON value.source_payload_id = payload.id
                 AND value.deleted_at IS NULL
                WHERE requested.operation = 'BASE_AMOUNT'
            ),
            candidates AS (
                -- 업종·지역의 현재 상태가 같은 수집 실행의 공고와 종료된 작업을 모두 가리킬 때만 사용한다.
                SELECT
                    status.bid_notice_id,
                    status.enrichment_type AS requirement_type,
                    status.processed_at AS attempted_at,
                    CASE status.status WHEN 'FETCH_FAILED' THEN 'FAILED' ELSE status.status END AS outcome,
                    'ENRICHMENT_STATUS'::varchar AS evidence_kind,
                    status.collection_run_id,
                    10 AS source_order,
                    status.id AS evidence_order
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

                UNION ALL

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

                UNION ALL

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
            ),
            ranked AS (
                SELECT
                    candidate.*,
                    ROW_NUMBER() OVER (
                        PARTITION BY candidate.bid_notice_id, candidate.requirement_type
                        ORDER BY
                            candidate.attempted_at,
                            candidate.evidence_kind,
                            candidate.source_order,
                            candidate.evidence_order
                    ) AS evidence_rank
                FROM candidates candidate
            )
            SELECT bid_notice_id, requirement_type, attempted_at, outcome, evidence_kind, collection_run_id
            FROM ranked
            WHERE evidence_rank = 1
            ORDER BY bid_notice_id, requirement_type
            """
    }
}
