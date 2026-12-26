package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningForecastQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidNoticeStandingReadPort
import kr.co.mate.mate_api.application.port.out.bid.analysis.ForecastOutcomeReadModel
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bidanalysis.BidAmountOutcome
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 저장해 둔 결과를 읽어, 목록과 성적표가 센 것과 같은 결과를 개찰 분석에도 보여 준다. */
@Service
class BidOpeningForecastQueryService(
    private val standings: BidNoticeStandingReadPort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidOpeningForecastQueryUseCase {
    @Transactional(readOnly = true)
    override fun getForecastOutcome(opening: BidOpeningQuery): BidAmountOutcomeResult? {
        if (opening.bidNoticeId <= 0 || opening.bidResultId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID와 개찰 결과 ID는 양수여야 합니다.")
        }
        publicationGuard.requirePublished(opening.bidNoticeId)
        return standings.findForecastOutcome(opening.bidNoticeId, opening.bidResultId)?.toResult()
    }

    private fun ForecastOutcomeReadModel.toResult(): BidAmountOutcomeResult {
        val outcome = BidAmountOutcome(standing.combinationCount, standing.sameAmountCompanyCount)
        return BidAmountOutcomeResult(
            bidAmount = bidAmount,
            bidRate = standing.rate,
            position = standing.position,
            expectedRank = standing.openingRank,
            belowMinimumOrder = standing.belowMinimumOrder,
            combinationCount = standing.combinationCount,
            sameAmountCompanyCount = standing.sameAmountCompanyCount,
            firstPlaceProbability = outcome.firstPlaceProbability,
            averageMultiple = outcome.averageMultiple(companyCount + 1),
        )
    }
}
