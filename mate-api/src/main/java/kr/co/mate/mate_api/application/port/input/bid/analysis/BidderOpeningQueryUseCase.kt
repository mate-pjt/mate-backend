package kr.co.mate.mate_api.application.port.input.bid.analysis

import java.math.BigDecimal

/** 한 업체가 참여한 개찰을 하나씩 보여 준다. 계산해 둔 개찰만 읽는다. */
interface BidderOpeningQueryUseCase {
    /**
     * 로그인한 계정이 지금 소속된 회사의 투찰을 최근 개찰부터 한 쪽씩 돌려준다.
     *
     * @param accountId 로그인한 계정 ID
     * @param query 기간, 업무, 쪽
     * @return 소속 회사가 없거나 투찰한 적이 없으면 빈 쪽
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이나 쪽이 범위를 벗어난 경우
     */
    fun getMyCompanyOpenings(
        accountId: Long,
        query: BidderOpeningPageQuery,
    ): BidOpeningPageResult<BidderOpeningResult>

    /**
     * 업체 하나의 투찰을 최근 개찰부터 한 쪽씩 돌려준다.
     *
     * @param bidderId 업체 검색과 순위가 알려 준 업체 ID
     * @param query 기간, 업무, 쪽
     * @return 계산할 수 있던 개찰만 담은 한 쪽
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이나 쪽이 범위를 벗어났거나 없는 업체인 경우
     */
    fun getBidderOpenings(
        bidderId: Int,
        query: BidderOpeningPageQuery,
    ): BidOpeningPageResult<BidderOpeningResult>
}

data class BidderOpeningPageQuery(
    val period: BidAnalysisPeriodQuery,
    /** true면 1순위였던 개찰만 */
    val isFirstPlaceOnly: Boolean,
    /** 0부터 센다. */
    val page: Int,
    val size: Int,
)

/** 목록에 보여 줄 투찰 하나다. */
data class BidderOpeningResult(
    val bid: BidderBidResult,
    val agencyName: String,
    val companyCount: Int,
    /** 원본 자료에서 금액이 사라졌거나, 순위와 확률을 계산한 뒤에 바뀌어 다시 계산하기 전이면 null이다. */
    val bidAmount: BigDecimal?,
    val belowMinimumOrder: Int?,
    val firstPlaceProbability: BigDecimal,
    val averageMultiple: BigDecimal,
)
