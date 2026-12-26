package kr.co.mate.mate_api.application.port.input.bid.analysis

import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import java.math.BigDecimal
import java.time.OffsetDateTime

/** AI 투찰가가 나온 공고를 찾는다. */
fun interface BidForecastListQueryUseCase {
    /**
     * 아직 마감하지 않았고 AI 투찰가를 보여 줄 수 있는 공고를 한 쪽씩 돌려준다. 투찰을 시작하기 전인 공고도 들어 있다.
     *
     * @param accountId 로그인한 계정 ID. 추천하는 금액은 공고 하나를 조회할 때와 같다.
     * @param query 고를 조건, 순서, 쪽
     * @return 조건에 맞는 공고 한 쪽. 예측한 뒤에 금액 조건이 바뀌어 투찰금액을 계산할 수 없게 된 공고는 빠지므로
     * 항목이 쪽 크기보다 적을 수 있다. 전체 건수에는 그런 공고도 들어 있다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 검색어가 100자를 넘거나 쪽이 범위를 벗어난 경우
     */
    fun getForecasts(
        accountId: Long,
        query: BidForecastListQuery,
    ): BidOpeningPageResult<BidForecastListItemResult>
}

data class BidForecastListQuery(
    /** null이면 모든 업무 */
    val bidType: BidType?,
    /** 공고명, 기관명, 공고번호의 일부. 비었거나 null이면 모든 공고에서 찾는다. */
    val keyword: String?,
    /** true면 계정의 맞춤 조건에 맞는 공고만. 저장한 조건이 없으면 회사 정보로 정한 기본 조건을 쓴다. */
    val isMatchedOnly: Boolean,
    val sort: BidForecastListSort,
    /** 0부터 센다. */
    val page: Int,
    val size: Int,
)

enum class BidForecastListSort {
    /** 투찰을 먼저 마감하는 공고부터 */
    CLOSING_SOON,

    /** 추천 금액의 1순위 확률이 참여 업체 평균의 몇 배인지가 높은 공고부터 */
    AVERAGE_MULTIPLE,

    /** 추천 금액의 1순위 확률이 높은 공고부터 */
    FIRST_PLACE_PROBABILITY,
}

/** 목록에 보여 줄 공고 하나와 그 AI 투찰가다. */
data class BidForecastListItemResult(
    val bidNoticeId: Long,
    val noticeName: String,
    val bidType: BidType,
    /** 수요기관. 수요기관을 모르면 공고기관이고, 둘 다 모르면 null이다. */
    val agencyName: String?,
    val closesAt: OffsetDateTime,
    val baseAmount: BigDecimal,
    val recommended: BidForecastResult.Bid,
    val expectedCompanyCount: Int,
    /** 실제 참여 수가 열에 여덟 번 들어오는 범위 */
    val expectedCompanyCountLow: Int,
    val expectedCompanyCountHigh: Int,
)
