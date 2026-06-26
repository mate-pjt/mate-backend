package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.mapper.toSummaryReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticeDetailQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDetailReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticePageResult
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.Condition
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * 공고 조회 persistence port의 jOOQ 구현체다.
 *
 * Q2에서는 목록 조회의 count/page SQL을 만들고, Q3에서 같은 adapter에 상세 조회 SQL을 이어 붙인다.
 */
@Repository
class BidNoticeQueryPersistenceAdapter(
    private val dsl: DSLContext,
    private val clock: Clock,
) : BidNoticeQueryPort {
    /**
     * 목록 조건으로 total count와 현재 page rows를 조회한다.
     *
     * 두 query는 같은 condition을 공유하고, 기본 정렬은 투찰 마감일 오름차순과 id 내림차순이다.
     */
    override fun findPage(query: BidNoticePageQuery): BidNoticePageResult {
        val condition = query.toCondition()
        val totalElements =
            dsl
                .selectCount()
                .from(BID_NOTICES)
                .where(condition)
                .fetchOne(0, Long::class.java)
                ?: 0L
        val items =
            dsl
                .selectFrom(BID_NOTICES)
                .where(condition)
                .orderBy(BID_NOTICES.BID_END_DATE.asc().nullsLast(), BID_NOTICES.ID.desc())
                .limit(query.size)
                .offset(query.offset)
                .fetch { it.toSummaryReadModel(clock.zone) }

        return BidNoticePageResult(
            items = items,
            page = query.page,
            size = query.size,
            totalElements = totalElements,
        )
    }

    /**
     * Q3 상세 조회 구현 자리다.
     *
     * 아직 상세 endpoint가 열리지 않았으므로 Q1/Q2에서는 null을 반환한다.
     */
    override fun findDetail(query: BidNoticeDetailQuery): BidNoticeDetailReadModel? = null

    private fun BidNoticePageQuery.toCondition(): Condition {
        var condition = BID_NOTICES.DELETED_AT.isNull

        normalizedKeyword()?.let { keyword ->
            condition =
                condition.and(
                    BID_NOTICES.NOTICE_NAME
                        .containsIgnoreCase(keyword)
                        .or(BID_NOTICES.ORDER_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.DEMAND_AGENCY_NAME.containsIgnoreCase(keyword))
                        .or(BID_NOTICES.BID_NTCE_NO.containsIgnoreCase(keyword)),
                )
        }

        bidCloseFrom?.let { from ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.ge(from.startOfDay()))
        }

        bidCloseTo?.let { to ->
            condition = condition.and(BID_NOTICES.BID_END_DATE.lt(to.nextDayStart()))
        }

        return condition
    }

    private fun BidNoticePageQuery.normalizedKeyword(): String? = keyword?.trim()?.takeIf { it.isNotEmpty() }

    private fun LocalDate.startOfDay(): OffsetDateTime = atStartOfDay(clock.zone).toOffsetDateTime()

    private fun LocalDate.nextDayStart(): OffsetDateTime = plusDays(1).atStartOfDay(clock.zone).toOffsetDateTime()
}
