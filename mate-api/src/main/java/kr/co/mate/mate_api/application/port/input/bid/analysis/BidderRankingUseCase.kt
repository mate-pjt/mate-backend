package kr.co.mate.mate_api.application.port.input.bid.analysis

import java.math.BigDecimal
import java.time.LocalDate

/** 1순위에 유리한 금액을 꾸준히 넣은 업체의 순위를 만들고 보여 준다. */
interface BidderRankingUseCase {
    /**
     * 만들어 둔 순위를 읽는다.
     *
     * @param period 모은 기간과 업무
     * @return 아직 만들지 않았거나 투찰을 충분히 한 업체가 없으면 업체 목록이 빈 순위
     * @throws kr.co.mate.mate_api.global.exception.MateException 기간이 3, 6, 12개월이 아닌 경우
     */
    fun getRanking(period: BidAnalysisPeriodQuery): BidderRankingResult

    /** 기간과 업무마다의 순위를 모두 다시 만든다. 만드는 동안에는 이전 순위가 보이고, 한 순위표는 한꺼번에 바뀐다. */
    fun refresh()
}

data class BidderRankingResult(
    /** 순위를 만든 개찰의 첫날과 마지막 날 */
    val from: LocalDate,
    val to: LocalDate,
    /** 순위에 들기 위한 최소 투찰 수 */
    val minimumBidCount: Int,
    /** 높은 순위부터 최대 100곳 */
    val bidders: List<Bidder>,
) {
    data class Bidder(
        val rank: Int,
        val bidderId: Int,
        val companyName: String,
        val mainRegion: String?,
        val bidCount: Int,
        val firstPlaceCount: Int,
        /** 넣은 금액의 1순위 확률을 모두 더한 값 */
        val expectedFirstPlaceCount: BigDecimal,
        /** 참여 업체가 1순위를 똑같이 나눠 가진다고 볼 때의 값 */
        val averageFirstPlaceCount: BigDecimal,
        /** 순위를 매기는 값. 앞의 두 값을 나눈 배율이다. */
        val averageMultiple: BigDecimal,
    )
}
