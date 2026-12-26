package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.LocalDate

/** 여러 개찰을 모아 한 업체가 1순위에 얼마나 유리한 금액을 넣어 왔는지 알려 준다. 계산해 둔 개찰만 읽는다. */
interface BidderPerformanceQueryUseCase {
    /**
     * 로그인한 계정이 지금 소속된 회사의 성적을 모은다.
     *
     * @param accountId 로그인한 계정 ID
     * @param period 모을 기간과 업무
     * @return 소속 회사가 없으면 업체가 null인 빈 성적, 회사가 한 번도 투찰하지 않았으면 요약이 null인 성적
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이 3, 6, 12개월이 아닌 경우
     */
    fun getMyCompanyPerformance(
        accountId: Long,
        period: BidAnalysisPeriodQuery,
    ): BidderPerformanceResult

    /**
     * 업체 하나의 성적을 모은다.
     *
     * @param bidderId 업체 검색과 순위가 알려 준 업체 ID
     * @param period 모을 기간과 업무
     * @return 기간 안에 투찰하지 않았으면 요약이 null인 성적
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이 잘못됐거나 없는 업체인 경우
     */
    fun getBidderPerformance(
        bidderId: Int,
        period: BidAnalysisPeriodQuery,
    ): BidderPerformanceResult
}

/** 분석할 기간과 업무다. */
data class BidAnalysisPeriodQuery(
    /** 오늘까지의 최근 몇 달. 3, 6, 12만 받는다. */
    val months: Int,
    /** null이면 모든 업무 */
    val bidType: BidType?,
)

/** 한 업체의 성적이다. 비율은 0부터 1까지, 사정률은 기초금액 대비 %다. */
data class BidderPerformanceResult(
    /** 우리 회사 성적에서 계정에 소속된 회사가 없으면 null이다. */
    val bidder: Bidder?,
    /** 분석한 개찰의 첫날과 마지막 날 */
    val from: LocalDate,
    val to: LocalDate,
    /** 계산할 수 있는 투찰이 하나도 없으면 null이고, 아래 목록은 모두 비어 있다. */
    val summary: Summary?,
    /**
     * 사정률을 0.1%p씩 나눈 분포. 예정가격이 나올 수 있는 구간과 이 업체가 투찰한 구간을 모두 담아 낮은 구간부터 끊기지 않고 이어진다.
     * 97% 미만과 103% 이상의 투찰은 [rateBands]에서만 센다.
     */
    val rateZones: List<RateZone>,
    val rateBands: List<RateBand>,
    /** 최근 투찰을 오래된 것부터 최대 100건 */
    val history: List<BidderBidResult>,
    /** 많이 투찰한 발주기관 최대 5곳 */
    val agencies: List<Agency>,
    /** 자주 만난 업체 최대 5곳 */
    val rivals: List<Rival>,
) {
    data class Bidder(
        val companyName: String,
        /** 한 시도 업체만 참가할 수 있던 개찰로 알아낸 시도. 모르면 null이다. */
        val mainRegion: String?,
    )

    data class Summary(
        val openingCount: Int,
        /** 예비가격이나 A값이 공개되지 않는 등 다시 계산할 수 없어서 뺀 투찰 수 */
        val excludedOpeningCount: Int,
        val firstPlaceCount: Int,
        /** 넣은 금액의 1순위 확률을 모두 더한 값 */
        val expectedFirstPlaceCount: BigDecimal,
        /** 참여 업체가 1순위를 똑같이 나눠 가진다고 볼 때의 값 */
        val averageFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
        val belowMinimumCount: Int,
        val medianCompanyCount: Int,
        /** 같은 개찰에 AI 투찰가를 넣었을 때. 채점한 개찰이 없으면 null이다. */
        val forecast: Forecast?,
    )

    /** AI 투찰가를 채점한 개찰만 모은 값이다. */
    data class Forecast(
        val openingCount: Int,
        val expectedFirstPlaceCount: BigDecimal,
        val averageMultiple: BigDecimal,
        /** 같은 개찰에서 이 업체가 넣은 금액의 1순위 확률을 모두 더한 값. AI 투찰가와 똑같은 개찰끼리 견줄 때 쓴다. */
        val bidderExpectedFirstPlaceCount: BigDecimal,
    )

    data class RateZone(
        val fromRate: BigDecimal,
        /** 추첨 확률대로라면 예정가격이 이 구간에 나올 비율 */
        val plannedPriceShare: BigDecimal,
        /** 이 업체가 이 구간에 투찰한 비율 */
        val bidShare: BigDecimal,
    )

    /** 투찰 사정률을 크게 나눈 구간이다. 시작 값을 포함하고 끝 값은 다음 구간에 든다. */
    data class RateBand(
        /** 가장 낮은 구간은 null이다. */
        val fromRate: BigDecimal?,
        /** 가장 높은 구간은 null이다. */
        val toRate: BigDecimal?,
        val bidCount: Int,
        /** 같은 개찰에 참여한 모든 업체가 이 구간에 넣은 비율 */
        val companyShare: BigDecimal,
        /** 이 구간에 투찰한 적이 없으면 null이다. */
        val averageMultiple: BigDecimal?,
        val belowMinimumCount: Int,
    )

    data class Agency(
        val agencyId: Int,
        val agencyName: String,
        val bidCount: Int,
        val firstPlaceCount: Int,
        val averageMultiple: BigDecimal,
    )

    data class Rival(
        val bidderId: Int,
        val companyName: String,
        val metCount: Int,
        /** 두 업체 중 이 업체가 1순위에 더 가까웠던 개찰 수 */
        val aheadCount: Int,
    )
}

/** 한 업체의 투찰 하나와 그 개찰의 AI 투찰가 결과다. */
data class BidderBidResult(
    val bidNoticeId: Long,
    val openedOn: LocalDate,
    val noticeName: String,
    val plannedPriceRate: BigDecimal,
    val bidRate: BigDecimal,
    val position: BidAmountPosition,
    val openingRank: Int?,
    /** AI 투찰가를 채점하지 않은 개찰이면 null이다. */
    val forecast: Forecast?,
) {
    /** 같은 개찰에 AI 투찰가를 한 곳 더 넣었을 때의 결과다. */
    data class Forecast(
        val rate: BigDecimal,
        val position: BidAmountPosition,
        val openingRank: Int?,
        /** AI 투찰가를 포함해 같은 금액을 낸 업체 수. 2 이상이면 순위를 함께 받고, 누가 앞설지는 추첨으로 정한다. */
        val sameAmountCompanyCount: Int,
    )
}
