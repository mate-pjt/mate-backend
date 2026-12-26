package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningFilter
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningPeriodReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderBidReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidderRivalReadModel
import kr.co.mate.mate_api.application.port.out.companymembership.CompanyMembershipQueryPort
import kr.co.mate.mate_api.application.port.out.companymembership.result.CompanyMembershipRecord
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyBasicProfileReadPort
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.math.BigDecimal
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** 한 업체의 투찰을 다루는 서비스 테스트가 함께 쓰는 자료다. */
internal object BidderBidSample {
    const val ACCOUNT_ID = 42L
    const val BIDDER_ID = 7
    val BIDDER = BidderReadModel(BIDDER_ID, "개찰 상호", "대전광역시")

    /** 한국 시각으로 2026년 12월 25일 새벽 1시다. */
    val CLOCK: Clock = Clock.fixed(OffsetDateTime.parse("2026-12-24T16:00:00Z").toInstant(), ZoneOffset.UTC)
    val OPENED_AT: OffsetDateTime = OffsetDateTime.parse("2026-12-01T02:00:00Z")

    fun standing(
        rate: String = "100",
        position: BidAmountPosition = BidAmountPosition.ELIGIBLE,
        openingRank: Int? = 2,
        combinationCount: Int = 0,
        sameAmountCompanyCount: Int = 1,
    ) = BidStandingReadModel(
        rate = BigDecimal(rate).setScale(4),
        position = position,
        openingRank = openingRank,
        belowMinimumOrder = if (position == BidAmountPosition.BELOW_MINIMUM) 1 else null,
        combinationCount = combinationCount,
        sameAmountCompanyCount = sameAmountCompanyCount,
    )

    fun bid(
        id: Long,
        mine: BidStandingReadModel? = standing(),
        companyCount: Int = 4,
        agencyId: Int = 1,
        reservePriceRange: Int? = 3,
        forecast: BidStandingReadModel? = null,
        openedAt: OffsetDateTime = OPENED_AT.plusDays(id),
    ) = BidderBidReadModel(
        bidResultId = id,
        bidNoticeId = id + 1000,
        noticeName = "공고 $id",
        agencyId = agencyId,
        agencyName = "기관 $agencyId",
        openedAt = openedAt,
        companyCount = companyCount,
        calculation = mine?.let { BidderBidReadModel.Calculation(BigDecimal("100.2818"), reservePriceRange, it, forecast) },
    )

    /** 소속 회사와 개찰 참여 기록을 고를 수 있는 우리 회사 찾기다. */
    fun myCompanyReader(
        bids: BidderBidReadPort,
        hasMembership: Boolean = true,
    ): MyCompanyBidderReader {
        val company = mock(CompanyBasicProfileReadModel::class.java)
        `when`(company.companyName).thenReturn("등록 상호")
        `when`(company.businessNumber).thenReturn(BUSINESS_NUMBER)
        val companies = CompanyBasicProfileReadPort { id -> company.takeIf { id == COMPANY_ID } }
        return MyCompanyBidderReader(memberships(hasMembership), companies, bids)
    }

    fun memberships(hasMembership: Boolean = true): CompanyMembershipQueryPort {
        val membership = mock(CompanyMembershipRecord::class.java)
        `when`(membership.companyId).thenReturn(COMPANY_ID)
        val memberships = mock(CompanyMembershipQueryPort::class.java)
        `when`(memberships.findActiveByAccountId(ACCOUNT_ID)).thenReturn(membership.takeIf { hasMembership })
        return memberships
    }

    /** 넣어 둔 투찰을 그대로 돌려주고 받은 조건을 적어 둔다. */
    class FakeBids(
        private val bids: List<BidderBidReadModel> = emptyList(),
        private val hasBidder: Boolean = true,
    ) : BidderBidReadPort {
        val filters = mutableSetOf<BidOpeningFilter>()
        var hasLookedUpBidder = false
            private set

        override fun findBidder(bidderId: Int): BidderReadModel? = lookUp(bidderId == BIDDER_ID)

        override fun findBidderByBusinessNumber(businessNumber: String): BidderReadModel? = lookUp(businessNumber == BUSINESS_NUMBER)

        private fun lookUp(isSame: Boolean): BidderReadModel? {
            hasLookedUpBidder = true
            return BIDDER.takeIf { hasBidder && isSame }
        }

        override fun findBiddersByName(
            name: String,
            limit: Int,
        ): List<BidderReadModel> = List(limit) { BIDDER.copy(bidderId = BIDDER_ID + it, companyName = "$name $it") }

        override fun countBids(
            bidderIds: Collection<Int>,
            filter: BidOpeningFilter,
        ): Map<Int, Int> = bidderIds.associateWith { it * 10 }.also { filters += filter }

        override fun findPeriod(filter: BidOpeningFilter): BidOpeningPeriodReadModel? {
            filters += filter
            val calculated = bids.filter { it.calculation != null }
            return if (calculated.isEmpty()) null else BidOpeningPeriodReadModel(calculated.first().openedAt, calculated.last().openedAt)
        }

        override fun findBids(
            bidderId: Int,
            filter: BidOpeningFilter,
        ): List<BidderBidReadModel> = bids.also { filters += filter }

        override fun countBidsByRateBand(
            bidderId: Int,
            filter: BidOpeningFilter,
            edges: List<BigDecimal>,
        ): List<Int> = listOf(2, 3, 4, 1).also { filters += filter }

        override fun findRivals(
            bidderId: Int,
            filter: BidOpeningFilter,
            limit: Int,
        ): List<BidderRivalReadModel> = listOf(BidderRivalReadModel(9, "경쟁사", metCount = 2, aheadCount = 1)).also { filters += filter }

        override fun findBidAmounts(
            bidderId: Int,
            bidResultIds: Collection<Long>,
        ): Map<Long, BigDecimal> = bidResultIds.filter { it != WITHOUT_AMOUNT }.associateWith { BigDecimal(it * 1_000_000) }
    }

    /** 원본에서 금액이 사라진 회차다. */
    const val WITHOUT_AMOUNT = 99L
    const val COMPANY_ID = 77L
    const val BUSINESS_NUMBER = "9990000001"
}
