package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidNoticeAnalysisResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidStandingReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/**
 * 개찰 전 공고에는 계정마다 조금씩 옮긴 금액을, 끝난 개찰에는 실제로 넣어 본 금액과 그 결과를 알려 준다.
 *
 * 예측과 개찰 계산은 사용자에게 공개된 공고에만 저장한다. 그래서 공개되지 않은 공고를 물으면 알려 줄 값이 없다.
 */
@Service
class BidNoticeAnalysisQueryService(
    private val forecasts: BidForecastReader,
    private val standings: BidNoticeStandingReadPort,
    private val myCompany: MyCompanyBidderReader,
) : BidNoticeAnalysisQueryUseCase {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun getAnalyses(
        accountId: Long,
        bidNoticeIds: List<Long>,
    ): List<BidNoticeAnalysisResult> {
        if (bidNoticeIds.size !in 1..MAX_NOTICE_COUNT || bidNoticeIds.any { it <= 0 }) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "ids는 양수인 공고 ID 1개부터 ${MAX_NOTICE_COUNT}개까지여야 합니다.")
        }
        val ids = bidNoticeIds.distinct()
        val opened = standings.findLatest(ids, myCompany.find(accountId)?.bidder?.bidderId)
        val upcoming = forecasts.findAll(accountId, ids.filter { opened[it]?.forecast == null })
        return ids.map { id ->
            BidNoticeAnalysisResult(
                bidNoticeId = id,
                forecast = opened[id]?.forecast?.toForecast() ?: (upcoming[id] as? BidForecastReading.Available)?.toForecast(),
                myCompanyResult = opened[id]?.bidder?.toStanding(),
            )
        }
    }

    private fun ForecastOutcomeReadModel.toForecast() = BidNoticeAnalysisResult.Forecast(bidAmount, standing.toStanding())

    private fun BidForecastReading.Available.toForecast() =
        BidNoticeAnalysisResult.Forecast(rule.bidAmountAt(recommendedRate), result = null)

    private fun BidStandingReadModel.toStanding() =
        BidNoticeAnalysisResult.Standing(position, openingRank, belowMinimumOrder, sameAmountCompanyCount)

    private companion object {
        const val MAX_NOTICE_COUNT = 100
    }
}
