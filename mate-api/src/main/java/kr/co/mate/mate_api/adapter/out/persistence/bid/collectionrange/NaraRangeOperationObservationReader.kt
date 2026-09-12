package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationObservationResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** 현재 target 페이지의 실행 집계를 한 SQL로 읽어 작업별 N+1과 서로 다른 관측 시각을 피한다. */
@Component
class NaraRangeOperationObservationReader(
    private val dsl: DSLContext,
) {
    /**
     * 삭제되지 않은 실제 등록 작업과 그 작업에 속한 활성 원문 job을 합산한다.
     * @param runIds 같은 RR 조회에서 확인한 현재 target들의 실행 ID다. 최대 100개다.
     * @return 실행별 작업 목록이다. 입력이 없으면 빈 map이며 실제 실행의 누락·불명 상태는 거절한다.
     * @throws MateException 상한 초과 또는 상태·집계·작업 누락은 정상 0으로 숨기지 않는다.
     */
    fun read(runIds: Set<Long>): Map<Long, List<NaraRangeOperationObservationResult>> {
        if (runIds.isEmpty()) return emptyMap()
        if (runIds.size > 100 || runIds.any { it <= 0 }) invalid()
        val o = NARA_COLLECTION_RUN_OPERATIONS
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val total = DSL.count(j.ID)
        val pending = DSL.count(j.ID).filterWhere(j.STATUS.`in`("RECEIVED", "PROCESSING", "RETRY_WAIT"))
        val processed = DSL.count(j.ID).filterWhere(j.STATUS.eq("PROCESSED"))
        val partial = DSL.count(j.ID).filterWhere(j.STATUS.eq("PARTIALLY_PROCESSED"))
        val failed = DSL.count(j.ID).filterWhere(j.STATUS.eq("FAILED"))
        val items = DSL.coalesce(DSL.sum(j.ITEM_COUNT), BigDecimal.ZERO)
        val failedItems = DSL.coalesce(DSL.sum(j.FAILED_ITEM_COUNT), BigDecimal.ZERO)
        val limit = runIds.size * NaraCollectionRunOperation.entries.size
        val rows =
            dsl
                .select(o.COLLECTION_RUN_ID, o.OPERATION, o.STATUS, total, pending, processed, partial, failed, items, failedItems)
                .from(o)
                .leftJoin(j)
                .on(j.COLLECTION_RUN_ID.eq(o.COLLECTION_RUN_ID))
                .and(j.COLLECTION_OPERATION.eq(o.OPERATION))
                .and(j.DELETED_AT.isNull)
                .where(o.COLLECTION_RUN_ID.`in`(runIds))
                .and(o.DELETED_AT.isNull)
                .groupBy(o.COLLECTION_RUN_ID, o.OPERATION, o.STATUS)
                .orderBy(o.COLLECTION_RUN_ID, o.OPERATION)
                .limit(limit + 1)
                .fetch()
        if (rows.size > limit) invalid()
        val result =
            rows.groupBy({ it[o.COLLECTION_RUN_ID] ?: invalid() }, { row ->
                val counts =
                    listOf(
                        row[total].toLong(),
                        row[pending].toLong(),
                        row[processed].toLong(),
                        row[partial].toLong(),
                        row[failed].toLong(),
                        row[items].longValueExact(),
                        row[failedItems].longValueExact(),
                    )
                if (counts.any { it < 0 } || counts[0] != counts[1] + counts[2] + counts[3] + counts[4] || counts[6] > counts[5]) invalid()
                NaraRangeOperationObservationResult(
                    NaraCollectionRunOperation.entries.firstOrNull { it.name == row[o.OPERATION] } ?: invalid(),
                    NaraCollectionRunOperationStatus.entries.firstOrNull { it.name == row[o.STATUS] } ?: invalid(),
                    counts[0],
                    counts[1],
                    counts[2],
                    counts[3],
                    counts[4],
                    counts[5],
                    counts[6],
                )
            })
        if (result.keys != runIds) invalid()
        return result.mapValues { (_, values) -> values.sortedBy { it.operation.ordinal } }
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)
}
