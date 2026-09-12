package kr.co.mate.mate_api.adapter.out.persistence.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPage
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageGroupSnapshot
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAcceptedPageSnapshot
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAcceptedPageProgressPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageResponseKind
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICE_SOURCE_PAYLOADS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PAGES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PLANS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUN_OPERATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.Table
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * count와 최소 컬럼 LEFT JOIN으로 접수 연결을 검산한다. 원문 JSON이나 식별자 배열을 읽지 않는다.
 * 호출자가 확보한 read-only RR에 참여하며 자체적으로 격리 수준을 바꾸지 않는다.
 */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
class NaraRangeAcceptedPageProgressReader(
    private val dsl: DSLContext,
) : NaraRangeAcceptedPageProgressPort {
    private val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
    private val raw = BID_NOTICE_SOURCE_PAYLOADS
    private val p = NARA_COLLECTION_COVERAGE_PAGES
    private val identityCount = DSL.field("cardinality({0})", Int::class.javaObjectType, p.ROW_IDENTITIES)

    override fun read(runId: Long): NaraRangeAcceptedPageSnapshot {
        val (plan, operationStatus) = header(runId)
        // 한쪽만 LIST로 선언한 job도 포함해야 손상된 연결을 미접수로 숨기지 않는다.
        val jobs = j.COLLECTION_RUN_ID.eq(runId).and(j.PAYLOAD_TYPE.eq("BID_NOTICE_LIST").or(j.COLLECTION_OPERATION.eq("BID_NOTICE_LIST")))
        // 이 테이블은 LIST 원문 전용이다. operation까지 손상된 고아도 제외하지 않고 센다.
        val raws = raw.COLLECTION_RUN_ID.eq(runId)
        // 원자 ingress의 세 저장소를 각각 세어 반대 방향의 고아까지 검출한다. 삭제 행도 숨기지 않는다.
        val jobCount = boundedCount(j, jobs)
        val metadataCount = boundedCount(p, p.COLLECTION_RUN_ID.eq(runId))
        val rawCount = boundedCount(raw, raws)
        intact(jobCount == metadataCount && jobCount == rawCount)
        val rows =
            dsl
                .select(
                    j.ID,
                    j.COLLECTION_RUN_ID,
                    j.COLLECTION_OPERATION,
                    j.PAYLOAD_TYPE,
                    j.BUSINESS_TYPE,
                    j.QUERY_TYPE,
                    j.PAGE_NO,
                    j.ITEM_COUNT,
                    j.STATUS,
                    j.DELETED_AT,
                    raw.ID,
                    raw.PROCESSING_JOB_ID,
                    raw.COLLECTION_RUN_ID,
                    raw.COLLECTION_OPERATION,
                    raw.OPERATION,
                    raw.ITEM_COUNT,
                    raw.DELETED_AT,
                    p.PROCESSING_JOB_ID,
                    p.SOURCE_PAYLOAD_ID,
                    p.COLLECTION_RUN_ID,
                    p.SOURCE_OPERATION,
                    p.QUERY_TYPE,
                    p.REQUEST_PAGE,
                    p.REQUEST_PAGE_SIZE,
                    p.WINDOW_START,
                    p.WINDOW_END_EXCLUSIVE,
                    p.RESPONSE_PAGE,
                    p.RESPONSE_PAGE_SIZE,
                    p.TOTAL_COUNT,
                    p.RESPONSE_KIND,
                    p.INVALID_REASON,
                    identityCount,
                ).from(j)
                .leftJoin(raw)
                .on(raw.PROCESSING_JOB_ID.eq(j.ID))
                .leftJoin(p)
                .on(p.PROCESSING_JOB_ID.eq(j.ID))
                .where(jobs)
                .limit(MAX_PAGES + 1)
                .fetch()
        if (rows.size > MAX_PAGES) throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        intact(rows.size == jobCount)
        val grouped = plan.expectedGroups.associateWith { sortedMapOf<Int, NaraRangeAcceptedPage>() }
        rows.forEach { row ->
            val (group, page) = page(row, runId, plan)
            // UNIQUE를 믿고 덮어쓰지 않는다. 손상된 같은 pageNo는 결과 일부가 아니라 전체 오류다.
            intact(grouped.getValue(group).putIfAbsent(page.pageNo, page) == null)
        }
        return NaraRangeAcceptedPageSnapshot(
            runId,
            plan,
            operationStatus,
            grouped.entries
                .sortedWith(compareBy({ it.key.sourceOperation.name }, { it.key.queryType.name }))
                .map { NaraRangeAcceptedPageGroupSnapshot(it.key, it.value.values.toList()) },
        )
    }

    /** 계획의 분 단위 exclusive 끝과 기존 run의 inclusive 초 끝을 비교한다. 저장 enum 오류도 업무 오류로 닫는다. */
    private fun header(runId: Long): Pair<NaraCollectionCoveragePlan, NaraCollectionRunOperationStatus> {
        val r = NARA_COLLECTION_RUNS
        val c = NARA_COLLECTION_COVERAGE_PLANS
        val g = NARA_COLLECTION_COVERAGE_GROUPS
        val o = NARA_COLLECTION_RUN_OPERATIONS
        val row =
            dsl
                .select(
                    r.WINDOW_START,
                    r.WINDOW_END,
                    r.STATUS,
                    r.DELETED_AT,
                    c.VERSION,
                    c.WINDOW_START,
                    c.WINDOW_END_EXCLUSIVE,
                    c.PAGE_SIZE,
                    o.STATUS,
                    o.DELETED_AT,
                ).from(r)
                .leftJoin(c)
                .on(c.COLLECTION_RUN_ID.eq(r.ID))
                .leftJoin(o)
                .on(o.COLLECTION_RUN_ID.eq(r.ID).and(o.OPERATION.eq("BID_NOTICE_LIST")))
                .where(r.ID.eq(runId))
                .fetchOne() ?: invalid()
        intact(row[r.DELETED_AT] == null && row[o.DELETED_AT] == null)
        storedEnum<NaraCollectionRunStatus>(row[r.STATUS])
        val status = storedEnum<NaraCollectionRunOperationStatus>(row[o.STATUS])
        val groups =
            dsl
                .select(g.SOURCE_OPERATION, g.QUERY_TYPE)
                .from(g)
                .where(g.COLLECTION_RUN_ID.eq(runId))
                .orderBy(g.SOURCE_OPERATION, g.QUERY_TYPE)
                .limit(7)
                .fetch { group(it[g.SOURCE_OPERATION], it[g.QUERY_TYPE]) }
        intact(groups.size in 1..6 && groups.toSet().size == groups.size)
        val plan =
            try {
                NaraCollectionCoveragePlan(
                    row[c.VERSION] ?: invalid(),
                    row[c.WINDOW_START]?.toInstant() ?: invalid(),
                    row[c.WINDOW_END_EXCLUSIVE]?.toInstant() ?: invalid(),
                    row[c.PAGE_SIZE] ?: invalid(),
                    groups.toSet(),
                )
            } catch (_: IllegalArgumentException) {
                invalid()
            }
        intact(row[r.WINDOW_START]?.toInstant() == plan.windowStart)
        intact(row[r.WINDOW_END]?.toInstant() == plan.windowEndExclusive.minusSeconds(1))
        return plan to status
    }

    /** bounded subquery를 먼저 세어 초과 데이터의 전체 행·배열을 메모리로 가져오지 않는다. */
    private fun boundedCount(
        table: Table<*>,
        condition: Condition,
    ): Int {
        val count =
            dsl.fetchCount(
                dsl
                    .selectOne()
                    .from(table)
                    .where(condition)
                    .limit(MAX_PAGES + 1),
            )
        if (count > MAX_PAGES) throw MateException(NaraRangeCollectionErrorCode.LIMIT_EXCEEDED)
        return count
    }

    /** 실제 raw/job 식별자·분 범위·그룹·응답 숫자를 비교한다. totalCount의 페이지 간 drift는 이 읽기에서 인증하지 않는다. */
    private fun page(
        row: Record,
        runId: Long,
        plan: NaraCollectionCoveragePlan,
    ): Pair<NaraCollectionCoverageGroup, NaraRangeAcceptedPage> {
        intact(row[j.DELETED_AT] == null && row[raw.DELETED_AT] == null)
        intact(row[j.ID] != null && row[j.ID] == row[p.PROCESSING_JOB_ID] && row[j.ID] == row[raw.PROCESSING_JOB_ID])
        intact(row[raw.ID] != null && row[raw.ID] == row[p.SOURCE_PAYLOAD_ID])
        intact(row[j.COLLECTION_RUN_ID] == runId && row[raw.COLLECTION_RUN_ID] == runId && row[p.COLLECTION_RUN_ID] == runId)
        intact(row[j.PAYLOAD_TYPE] == "BID_NOTICE_LIST" && row[j.COLLECTION_OPERATION] == "BID_NOTICE_LIST")
        intact(row[raw.COLLECTION_OPERATION] == "BID_NOTICE_LIST" && row[p.INVALID_REASON] == null)
        val group = group(row[p.SOURCE_OPERATION], row[p.QUERY_TYPE])
        intact(group in plan.expectedGroups && row[j.BUSINESS_TYPE] == group.sourceOperation.bidType.name)
        intact(row[j.QUERY_TYPE] == group.queryType.name && row[raw.OPERATION] == group.sourceOperation.name)
        val page = row[p.REQUEST_PAGE] ?: invalid()
        val count = row[identityCount] ?: invalid()
        val total = row[p.TOTAL_COUNT] ?: invalid()
        intact(page in 1..10_000 && row[j.PAGE_NO] == page && row[p.REQUEST_PAGE_SIZE] == plan.pageSize)
        intact(row[p.WINDOW_START]?.toInstant() == plan.windowStart && row[p.WINDOW_END_EXCLUSIVE]?.toInstant() == plan.windowEndExclusive)
        intact(count in 0..plan.pageSize && row[j.ITEM_COUNT] == count && row[raw.ITEM_COUNT] == count && total >= 0)
        when (storedEnum<NaraCollectionCoverageResponseKind>(row[p.RESPONSE_KIND])) {
            NaraCollectionCoverageResponseKind.PAGE -> intact(row[p.RESPONSE_PAGE] == page && row[p.RESPONSE_PAGE_SIZE] == plan.pageSize)
            NaraCollectionCoverageResponseKind.EXPLICIT_NO_DATA -> {
                intact(page == 1 && total == 0L && count == 0)
                intact(row[p.RESPONSE_PAGE] == null || row[p.RESPONSE_PAGE] == page)
                intact(row[p.RESPONSE_PAGE_SIZE] == null || row[p.RESPONSE_PAGE_SIZE] == plan.pageSize)
            }
        }
        return group to NaraRangeAcceptedPage(page, total, count, storedEnum<NaraSourcePayloadJobStatus>(row[j.STATUS]))
    }

    /** 지원 밖의 저장된 source/query를 null이나 다른 그룹으로 추정하지 않고 전체 손상으로 분류한다. */
    private fun group(
        source: String?,
        query: String?,
    ): NaraCollectionCoverageGroup {
        val type = storedEnum<NaraBidNoticeQueryType>(query)
        intact(type == NaraBidNoticeQueryType.REGISTERED_AT || type == NaraBidNoticeQueryType.CHANGED_AT)
        return NaraCollectionCoverageGroup(storedEnum<NaraSourceOperation>(source), type)
    }

    /** 알 수 없는 저장 enum이 valueOf 예외 500으로 새지 않도록 같은 무결성 오류로 변환한다. */
    private inline fun <reified T : Enum<T>> storedEnum(value: String?): T = enumValues<T>().firstOrNull { it.name == value } ?: invalid()

    /** false인 저장 불변식은 일부 페이지 누락으로 바꾸지 않는다. */
    private fun intact(condition: Boolean) {
        if (!condition) invalid()
    }

    private fun invalid(): Nothing = throw MateException(NaraRangeCollectionErrorCode.INVALID_HISTORY)

    private companion object {
        const val MAX_PAGES = 60_000
    }
}
