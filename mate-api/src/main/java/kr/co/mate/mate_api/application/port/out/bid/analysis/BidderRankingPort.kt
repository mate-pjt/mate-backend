package kr.co.mate.mate_api.application.port.out.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.time.OffsetDateTime

/** 기간과 업무마다의 업체 순위표를 만들고 읽는다. */
interface BidderRankingPort {
    /**
     * 모든 순위표를 계산해 둔 개찰에서 다시 만들어 한꺼번에 바꾼다. 바뀌는 중간 상태는 보이지 않는다.
     *
     * 기간마다 업무별 순위표와 모든 업무를 합친 순위표를 만든다.
     *
     * @param openedFromByMonths 순위표의 기간(개월)과, 그 기간이 시작하는 시각. 그 시각부터 열린 개찰만 모은다.
     *   하나 이상 넣고, 기간이 길수록 시작하는 시각이 같거나 일러야 한다. 긴 기간은 짧은 기간을 더해 만든다.
     * @param minimumBidCount 투찰이 이보다 적은 업체는 뺀다.
     * @param limit 순위표마다 최대 업체 수
     */
    fun replaceAll(
        openedFromByMonths: Map<Int, OffsetDateTime>,
        minimumBidCount: Int,
        limit: Int,
    )

    /**
     * @param table 순위표의 기간과 업무
     * @return 높은 순위부터. 아직 만들지 않았으면 빈 목록
     */
    fun find(table: BidderRankingTable): List<RankedBidderReadModel>
}

/** 순위표 하나를 가리킨다. */
data class BidderRankingTable(
    /** 최근 몇 달을 모았는지 */
    val months: Int,
    /** null이면 모든 업무 */
    val bidType: BidType?,
)

data class RankedBidderReadModel(
    val rank: Int,
    val bidder: BidderReadModel,
    val bidCount: Int,
    val firstPlaceCount: Int,
    val expectedFirstPlaceCount: Double,
    val averageFirstPlaceCount: Double,
    /** 순위표를 만든 개찰의 처음과 마지막. 같은 순위표에서는 모두 같다. */
    val period: BidOpeningPeriodReadModel,
)
