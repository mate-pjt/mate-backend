package kr.co.mate.mate_api.adapter.out.persistence.bid.collectioncoverage

import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageManagedScope
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryAttempt
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryEvidence
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQueryPort
import kr.co.mate.mate_api.application.port.out.bid.collectioncoverage.NaraCoverageQuerySnapshot
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_GROUPS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_MANAGED_SCOPES
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_PLANS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_COVERAGE_VERIFICATIONS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_COLLECTION_RUNS
import kr.co.mate.mate_api.generated.jooq.tables.references.NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraCollectionCoverageErrorCode
import org.jooq.Condition
import org.jooq.DSLContext
import org.jooq.Field
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 종류별 limit+1 단일 SQL을 사용한다. 48칸마다 DB에 재조회하거나 초과 행을 잘라 성공시키지 않는다. */
@Repository
class NaraCoverageQueryAdapter(
    private val dsl: DSLContext,
) : NaraCoverageQueryPort {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun read(
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        asOf: Instant,
    ): NaraCoverageQuerySnapshot =
        NaraCoverageQuerySnapshot(
            readScopes(interval, groups, asOf),
            readEvidence(interval, groups, asOf),
            readAttempts(interval, groups, asOf),
        )

    /** 접수 시각까지 확정된 실제 그룹 범위만 읽으며 출처별 중복도 조회 행 상한에 포함한다. */
    private fun readScopes(
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        asOf: Instant,
    ): List<NaraCoverageManagedScope> {
        val s = NARA_COLLECTION_COVERAGE_MANAGED_SCOPES
        return bounded(
            dsl
                .selectFrom(s)
                .where(overlaps(s.WINDOW_START, s.WINDOW_END_EXCLUSIVE, interval))
                .and(groupCondition(s.SOURCE_OPERATION, s.QUERY_TYPE, groups))
                .and(s.ACCEPTED_AT.le(asOf.atOffset(ZoneOffset.UTC)))
                .limit(ROW_LIMIT + 1)
                .fetch(),
        ).map {
            NaraCoverageManagedScope(
                group(it.sourceOperation!!, it.queryType!!),
                NaraCoverageInterval(it.windowStart!!.toInstant(), it.windowEndExclusive!!.toInstant()),
            )
        }
    }

    /** run 상태 필터를 두지 않아 실패 run에 남은 부분 그룹 인증을 읽을 수 있다. */
    private fun readEvidence(
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        asOf: Instant,
    ): List<NaraCoverageQueryEvidence> {
        val v = NARA_COLLECTION_COVERAGE_VERIFICATIONS
        val p = NARA_COLLECTION_COVERAGE_PLANS
        val r = NARA_COLLECTION_RUNS
        return bounded(
            dsl
                .select(
                    v.COLLECTION_RUN_ID,
                    v.SOURCE_OPERATION,
                    v.QUERY_TYPE,
                    p.WINDOW_START,
                    p.WINDOW_END_EXCLUSIVE,
                    v.VERIFIED_AT,
                    v.PAGE_COUNT,
                    v.TOTAL_COUNT,
                ).from(v)
                .join(p)
                .on(p.COLLECTION_RUN_ID.eq(v.COLLECTION_RUN_ID))
                .join(r)
                .on(r.ID.eq(v.COLLECTION_RUN_ID))
                .where(r.DELETED_AT.isNull)
                .and(overlaps(p.WINDOW_START, p.WINDOW_END_EXCLUSIVE, interval))
                .and(groupCondition(v.SOURCE_OPERATION, v.QUERY_TYPE, groups))
                .and(v.VERIFIED_AT.le(asOf.atOffset(ZoneOffset.UTC)))
                .limit(ROW_LIMIT + 1)
                .fetch(),
        ).map {
            NaraCoverageQueryEvidence(
                it[v.COLLECTION_RUN_ID]!!,
                group(it[v.SOURCE_OPERATION]!!, it[v.QUERY_TYPE]!!),
                NaraCoverageInterval(it[p.WINDOW_START]!!.toInstant(), it[p.WINDOW_END_EXCLUSIVE]!!.toInstant()),
                it[v.VERIFIED_AT]!!.toInstant(),
                it[v.PAGE_COUNT]!!,
                it[v.TOTAL_COUNT]!!,
            )
        }
    }

    /** strict은 불변 계획, legacy는 접수 job에서 알려진 그룹만 사용한다. 페이지 중복은 DISTINCT run×group으로 제거한다. */
    private fun readAttempts(
        interval: NaraCoverageInterval,
        groups: Set<NaraCollectionCoverageGroup>,
        asOf: Instant,
    ): List<NaraCoverageQueryAttempt> {
        val r = NARA_COLLECTION_RUNS
        val p = NARA_COLLECTION_COVERAGE_PLANS
        val g = NARA_COLLECTION_COVERAGE_GROUPS
        val j = NARA_SOURCE_PAYLOAD_PROCESSING_JOBS
        val legacySource =
            DSL
                .case_()
                .`when`(j.BUSINESS_TYPE.eq("CONSTRUCTION"), "GET_BID_PBLANC_LIST_INFO_CNSTWK")
                .`when`(j.BUSINESS_TYPE.eq("GOODS"), "GET_BID_PBLANC_LIST_INFO_THNG")
                .`when`(j.BUSINESS_TYPE.eq("SERVICE"), "GET_BID_PBLANC_LIST_INFO_SERVC")
                .otherwise(DSL.inline(null as String?))
        val source = DSL.coalesce(g.SOURCE_OPERATION, legacySource)
        val queryType = DSL.coalesce(g.QUERY_TYPE, j.QUERY_TYPE)
        val start = DSL.coalesce(p.WINDOW_START, r.WINDOW_START)
        val end = DSL.coalesce(p.WINDOW_END_EXCLUSIVE, DSL.field("{0} + interval '1 second'", OffsetDateTime::class.java, r.WINDOW_END))
        return bounded(
            dsl
                .selectDistinct(r.ID, r.STATUS, r.STARTED_AT, source, queryType, start, end, p.COLLECTION_RUN_ID)
                .from(r)
                .leftJoin(p)
                .on(p.COLLECTION_RUN_ID.eq(r.ID))
                .leftJoin(g)
                .on(g.COLLECTION_RUN_ID.eq(p.COLLECTION_RUN_ID))
                .leftJoin(j)
                .on(
                    j.COLLECTION_RUN_ID
                        .eq(r.ID)
                        .and(p.COLLECTION_RUN_ID.isNull)
                        .and(j.COLLECTION_OPERATION.eq("BID_NOTICE_LIST"))
                        .and(j.DELETED_AT.isNull),
                ).where(r.DELETED_AT.isNull)
                .and(overlaps(start, end, interval))
                .and(groupCondition(source, queryType, groups))
                .and(r.STARTED_AT.le(asOf.atOffset(ZoneOffset.UTC)))
                .limit(ROW_LIMIT + 1)
                .fetch(),
        ).map {
            NaraCoverageQueryAttempt(
                it[r.ID]!!,
                group(it[source]!!, it[queryType]!!),
                NaraCoverageInterval(it[start]!!.toInstant(), it[end]!!.toInstant()),
                NaraCollectionRunStatus.valueOf(it[r.STATUS]!!),
                it[r.STARTED_AT]!!.toInstant(),
                it[p.COLLECTION_RUN_ID] == null,
            )
        }
    }

    /** SQL의 반개구간 겹침 조건은 맞닿은 끝점만 있는 행을 배제한다. */
    private fun overlaps(
        start: Field<OffsetDateTime?>,
        end: Field<OffsetDateTime?>,
        interval: NaraCoverageInterval,
    ): Condition = start.lt(interval.endExclusive.atOffset(ZoneOffset.UTC)).and(end.gt(interval.start.atOffset(ZoneOffset.UTC)))

    /** 부분집합 조건을 업무·조회 기준 쌍으로 묶어 다른 업무의 동일 조회 기준이 섞이지 않게 한다. */
    private fun groupCondition(
        source: Field<String?>,
        queryType: Field<String?>,
        groups: Set<NaraCollectionCoverageGroup>,
    ): Condition =
        groups.fold(DSL.falseCondition() as Condition) { condition, group ->
            condition.or(source.eq(group.sourceOperation.name).and(queryType.eq(group.queryType.name)))
        }

    private fun group(
        source: String,
        queryType: String,
    ) = NaraCollectionCoverageGroup(NaraSourceOperation.valueOf(source), NaraBidNoticeQueryType.valueOf(queryType))

    /** limit+1의 마지막 행은 성공 데이터가 아니라 초과 감지용이다. 변환·응답 생성 전에 전부 거절한다. */
    private fun <T> bounded(rows: List<T>): List<T> {
        if (rows.size > ROW_LIMIT) throw MateException(NaraCollectionCoverageErrorCode.QUERY_LIMIT_EXCEEDED)
        return rows
    }

    companion object {
        private const val ROW_LIMIT = 10_000
    }
}
