package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountPosition
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** 계산해 둔 개찰에서 한 업체의 투찰을 읽는다. */
interface BidderBidReadPort {
    /**
     * @param bidderId 업체 ID
     * @return 개찰에 참여한 적이 없는 ID면 null
     */
    fun findBidder(bidderId: Int): BidderReadModel?

    /**
     * @param businessNumber 숫자 10자리 사업자번호
     * @return 개찰에 참여한 적이 없는 업체면 null
     */
    fun findBidderByBusinessNumber(businessNumber: String): BidderReadModel?

    /**
     * 상호에 검색어가 들어간 업체를 찾는다. 대소문자는 가리지 않는다.
     *
     * @param name 상호의 일부
     * @param limit 최대 업체 수
     * @return 상호가 검색어와 같은 업체, 검색어로 시작하는 업체, 나머지 순서. 같은 순서에서는 최근에 개찰에 참여한 업체가 먼저다.
     */
    fun findBiddersByName(
        name: String,
        limit: Int,
    ): List<BidderReadModel>

    /**
     * 업체마다 참여한 개찰을 센다. 다시 계산할 수 없는 개찰도 센다.
     *
     * @param bidderIds 업체 ID
     * @param filter 기간과 업무
     * @return 업체 ID마다의 개찰 수. 기간 안에 참여하지 않은 업체는 0이다.
     */
    fun countBids(
        bidderIds: Collection<Int>,
        filter: BidOpeningFilter,
    ): Map<Int, Int>

    /**
     * 계산할 수 있던 개찰의 첫 개찰과 마지막 개찰을 찾는다.
     *
     * @param filter 기간과 업무
     * @return 기간 안에 개찰이 없으면 null
     */
    fun findPeriod(filter: BidOpeningFilter): BidOpeningPeriodReadModel?

    /**
     * 한 업체의 투찰을 오래된 개찰부터 읽는다.
     *
     * @param bidderId 업체 ID
     * @param filter 기간과 업무
     * @return 계산하지 못한 개찰도 담는다.
     */
    fun findBids(
        bidderId: Int,
        filter: BidOpeningFilter,
    ): List<BidderBidReadModel>

    /**
     * 한 업체가 참여한 개찰에서 모든 업체의 투찰을 사정률 구간마다 센다.
     *
     * @param bidderId 업체 ID
     * @param filter 기간과 업무
     * @param edges 구간을 나누는 비율(%). 낮은 값부터다.
     * @return 낮은 구간부터 센 투찰 수. 크기는 edges보다 하나 크다.
     */
    fun countBidsByRateBand(
        bidderId: Int,
        filter: BidOpeningFilter,
        edges: List<BigDecimal>,
    ): List<Int>

    /**
     * 같은 개찰에서 자주 만난 업체를 찾는다.
     *
     * @param bidderId 업체 ID
     * @param filter 기간과 업무
     * @param limit 최대 업체 수
     * @return 많이 만난 업체부터
     */
    fun findRivals(
        bidderId: Int,
        filter: BidOpeningFilter,
        limit: Int,
    ): List<BidderRivalReadModel>

    /**
     * 한 업체가 실제로 낸 금액을 원본 개찰 결과에서 찾는다.
     *
     * @param bidderId 업체 ID
     * @param bidResultIds 개찰 회차 ID
     * @return 회차 ID마다의 투찰금액(원). 원본에 금액이 없거나 계산한 뒤에 바뀐 회차는 빠진다.
     */
    fun findBidAmounts(
        bidderId: Int,
        bidResultIds: Collection<Long>,
    ): Map<Long, BigDecimal>
}

/** 여러 개찰을 모을 때의 조건이다. */
data class BidOpeningFilter(
    /** 이 시각부터 열린 개찰 */
    val openedFrom: OffsetDateTime,
    /** null이면 모든 업무 */
    val bidType: BidType?,
)

data class BidderReadModel(
    val bidderId: Int,
    val companyName: String,
    /** 참여한 개찰 중 한 시도 업체만 참가할 수 있던 가장 최근 개찰의 시도. 그런 개찰이 없으면 null이다. */
    val regionName: String?,
)

data class BidOpeningPeriodReadModel(
    val firstOpenedAt: OffsetDateTime,
    val lastOpenedAt: OffsetDateTime,
)

/** 개찰 하나에 넣은 투찰 하나다. */
data class BidderBidReadModel(
    val bidResultId: Long,
    val bidNoticeId: Long,
    val noticeName: String,
    val agencyId: Int,
    val agencyName: String,
    val openedAt: OffsetDateTime,
    val companyCount: Int,
    /** 다시 계산할 수 없는 개찰이면 null이다. */
    val calculation: Calculation?,
) {
    data class Calculation(
        val plannedPriceRate: BigDecimal,
        /** 예비가격 범위. ±2%면 2, ±3%면 3이고 알 수 없으면 null이다. */
        val reservePriceRange: Int?,
        val mine: BidStandingReadModel,
        /** 같은 개찰에 AI 투찰가를 한 곳 더 넣었을 때. 채점하지 않았으면 null이다. */
        val forecast: BidStandingReadModel?,
    )
}

/** 투찰 하나가 개찰에서 놓인 자리와, 추첨이 달랐다면 1순위였을 조합 수다. */
data class BidStandingReadModel(
    val rate: BigDecimal,
    val position: BidAmountPosition,
    val openingRank: Int?,
    val belowMinimumOrder: Int?,
    val combinationCount: Int,
    val sameAmountCompanyCount: Int,
)

data class BidderRivalReadModel(
    val bidderId: Int,
    val companyName: String,
    val metCount: Int,
    val aheadCount: Int,
)
