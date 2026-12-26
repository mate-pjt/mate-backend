package kr.co.mate.mate_api.application.port.out.bid.analysis

import java.math.BigDecimal

/** 끝난 개찰에서 AI 투찰가와 한 업체가 놓인 자리를 읽는다. */
interface BidNoticeStandingReadPort {
    /**
     * 공고마다 가장 최근 개찰의 자리를 읽는다. 업체를 고르면 그 업체가 참여한 개찰부터 찾는다.
     *
     * @param bidNoticeIds 공고 ID
     * @param bidderId 함께 찾을 업체 ID. 없으면 null
     * @return 공고 ID마다의 자리. 개찰 전이거나 계산할 수 없는 개찰뿐인 공고는 빠진다.
     */
    fun findLatest(
        bidNoticeIds: Collection<Long>,
        bidderId: Int?,
    ): Map<Long, BidNoticeStandingReadModel>

    /**
     * 회차 하나에 AI 투찰가를 넣어 본 결과를 읽는다.
     *
     * @param bidNoticeId 공고 ID
     * @param bidResultId 그 공고의 개찰 결과 회차 ID
     * @return 예측이 없던 공고거나, 아직 넣어 보지 않았거나, 개찰을 다시 계산해 다시 넣어 볼 차례거나, 지금은 계산할 수 없는 회차면 null
     */
    fun findForecastOutcome(
        bidNoticeId: Long,
        bidResultId: Long,
    ): ForecastOutcomeReadModel?
}

/** 개찰 하나에서 AI 투찰가와 업체가 놓인 자리다. */
data class BidNoticeStandingReadModel(
    /** AI 투찰가를 넣어 보지 않은 개찰이면 null이다. */
    val forecast: ForecastOutcomeReadModel?,
    /** 업체를 고르지 않았거나 그 업체가 참여하지 않았으면 null이다. */
    val bidder: BidStandingReadModel?,
)

data class ForecastOutcomeReadModel(
    val bidAmount: BigDecimal,
    val standing: BidStandingReadModel,
    /** AI 투찰가를 뺀 실제 참여 업체 수 */
    val companyCount: Int,
)
