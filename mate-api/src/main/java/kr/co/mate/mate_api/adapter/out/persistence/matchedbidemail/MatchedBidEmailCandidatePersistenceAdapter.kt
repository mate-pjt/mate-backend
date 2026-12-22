package kr.co.mate.mate_api.adapter.out.persistence.matchedbidemail

import kr.co.mate.mate_api.adapter.out.persistence.bid.classification.BidNoticeClassificationRowSource
import kr.co.mate.mate_api.adapter.out.persistence.bid.publiclist.PublicBidNoticeListRowQuerySpecFactory
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListSort
import kr.co.mate.mate_api.application.port.input.bid.notice.query.BidNoticeListView
import kr.co.mate.mate_api.application.port.out.bid.notice.PublicBidNoticeListRowPageQuery
import kr.co.mate.mate_api.application.port.out.bid.notice.query.BidNoticePageQuery
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidatePort
import kr.co.mate.mate_api.application.port.out.matchedbidemail.MatchedBidEmailCandidateQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailCard
import kr.co.mate.mate_api.domain.matchedbidemail.MatchedBidEmailClassification
import kr.co.mate.mate_api.generated.jooq.tables.references.BID_NOTICES
import org.jooq.DSLContext
import org.jooq.Record
import org.jooq.Select
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.ZoneOffset

/** 기존 분류 구성과 목록 조건을 그대로 사용하되 회차가 지정한 공고의 이메일 표시 값만 읽는다. */
@Repository
class MatchedBidEmailCandidatePersistenceAdapter(
    private val dsl: DSLContext,
    private val rowSource: BidNoticeClassificationRowSource,
    private val querySpec: PublicBidNoticeListRowQuerySpecFactory,
) : MatchedBidEmailCandidatePort {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun find(query: MatchedBidEmailCandidateQuery): List<MatchedBidEmailCard> {
        if (query.bidNoticeIds.isEmpty()) return emptyList()
        return select(query).fetch { row ->
            MatchedBidEmailCard(
                bidNoticeId = requireNotNull(row[BID_NOTICES.ID]),
                noticeName = requireNotNull(row[BID_NOTICES.NOTICE_NAME]),
                bidType = BidType.valueOf(requireNotNull(row[BID_NOTICES.BID_TYPE])),
                demandAgencyName = row[BID_NOTICES.DEMAND_AGENCY_NAME],
                bidEndAt = row[BID_NOTICES.BID_END_DATE]?.toInstant(),
                estimatedPrice = row[BID_NOTICES.ESTIMATED_PRICE],
                classifications =
                    listOf(
                        MatchedBidEmailClassification(
                            row.get("email_classification", String::class.java),
                            // 미확인 금액과 실제 0원은 다르므로 값이 없으면 null을 유지한다.
                            row.get("email_base_amount", BigDecimal::class.java),
                        ),
                    ),
            )
        }
    }

    /** 후보 ID 조건을 본문과 분류 행 양쪽에 명시한다. 실행계획 검증도 실제 조회와 같은 SQL을 사용한다. */
    internal fun select(query: MatchedBidEmailCandidateQuery): Select<out Record> {
        val rows = rowSource.create(query.bidNoticeIds)
        val listQuery = listQuery(query)
        return dsl
            .select(
                BID_NOTICES.ID,
                BID_NOTICES.NOTICE_NAME,
                BID_NOTICES.BID_TYPE,
                BID_NOTICES.DEMAND_AGENCY_NAME,
                BID_NOTICES.BID_END_DATE,
                BID_NOTICES.ESTIMATED_PRICE,
                rows.bidClsfcNo.`as`("email_classification"),
                rows.baseAmount.`as`("email_base_amount"),
            ).from(BID_NOTICES)
            .join(rows.table)
            .on(rows.bidNoticeId.eq(BID_NOTICES.ID))
            .where(BID_NOTICES.ID.`in`(query.bidNoticeIds))
            .and(rows.bidNoticeId.`in`(query.bidNoticeIds))
            .and(querySpec.condition(listQuery, rows, null))
            .orderBy(querySpec.orderFields(listQuery, rows, null))
    }

    /** 개인 일정·금액 조건은 원래 의미로 옮기고, 원문 게시일 조건과 페이지 잘라내기는 사용하지 않는다. */
    private fun listQuery(query: MatchedBidEmailCandidateQuery): PublicBidNoticeListRowPageQuery {
        val filter = query.filter
        return PublicBidNoticeListRowPageQuery(
            noticeQuery =
                BidNoticePageQuery(
                    keyword = null,
                    bidTypes = filter.bidTypes,
                    statuses = emptySet(),
                    progressStates = emptySet(),
                    regionCodes = filter.regionCodes,
                    industryCodes = filter.industryCodes,
                    contractMethods = filter.contractMethods,
                    noticePublishedFrom = null,
                    noticePublishedTo = null,
                    bidCloseFrom = null,
                    bidCloseTo = null,
                    estimatedPriceMin = null,
                    estimatedPriceMax = null,
                    page = 0,
                    size = 1,
                    sort = BidNoticeListSort.BID_CLOSE_ASC,
                    requestedAt = query.queriedAt.atOffset(ZoneOffset.UTC),
                ),
            view = BidNoticeListView.ALL,
            dateType = filter.dateType,
            dateFrom = filter.dateFrom,
            dateTo = filter.dateTo,
            amountType = filter.amountType,
            amountMin = filter.amountMin,
            amountMax = filter.amountMax,
            regionOnly = filter.regionOnly,
            jointContract = filter.jointContract,
        )
    }
}
