package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningSummaryResult
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.BidPriceCompetitorPolicy
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 저장된 개찰 결과를 읽어 요청할 때마다 계산한다.
 *
 * 결과를 따로 저장하지 않아 수집이 고쳐지면 다음 요청부터 바로 반영된다. 읽는 도중 수집이 회차를 바꿔 써도 예비가격과
 * 참여업체가 섞이지 않도록 한 시점의 자료만 본다.
 */
@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class BidOpeningAnalysisQueryService(
    private val sourcePort: BidOpeningSourcePort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) : BidOpeningAnalysisQueryUseCase {
    override fun getSummary(query: BidOpeningQuery): BidOpeningSummaryResult {
        val source = load(query)
        source.missingReason()?.let { return BidOpeningSummaryResult(status = it, competition = null) }
        val analysis = source.toAnalysis()
        return if (analysis.matchesOpeningResult(announced = source.participants.filter { it.openingRank == 1 })) {
            BidOpeningSummaryResult(BidOpeningAnalysisStatus.AVAILABLE, analysis.competition())
        } else {
            BidOpeningSummaryResult(BidOpeningAnalysisStatus.RESULT_MISMATCH, competition = null)
        }
    }

    private fun load(query: BidOpeningQuery): BidOpeningSourceReadModel {
        if (query.bidNoticeId <= 0 || query.bidResultId <= 0) invalidInput("공고 ID와 개찰 결과 ID는 양수여야 합니다.")
        publicationGuard.requirePublished(query.bidNoticeId)
        return sourcePort.find(query.bidNoticeId, query.bidResultId)
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "개찰 결과를 찾을 수 없습니다. id=${query.bidResultId}")
    }

    /** 계산에 필요한 값 중 가장 먼저 빠진 것을 고른다. 모두 있으면 null이다. */
    private fun BidOpeningSourceReadModel.missingReason(): BidOpeningAnalysisStatus? =
        when {
            !hasPlannedPrice() -> BidOpeningAnalysisStatus.RESERVE_PRICE_MISSING
            competitors().isEmpty() -> BidOpeningAnalysisStatus.PARTICIPANT_MISSING
            !lowerLimitRate.isPositive() -> BidOpeningAnalysisStatus.LOWER_LIMIT_MISSING
            aValue == null -> BidOpeningAnalysisStatus.A_VALUE_UNKNOWN
            else -> null
        }

    private fun BidOpeningSourceReadModel.hasPlannedPrice(): Boolean =
        reservePrices.size == ReservePriceDraw.RESERVE_PRICE_COUNT && baseAmount.isPositive() && plannedPrice.isPositive()

    private fun BidOpeningSourceReadModel.competitors() =
        participants.filter { BidPriceCompetitorPolicy.isCompetitor(it.bidAmount, it.resultRemark) }

    private fun BidOpeningSourceReadModel.toAnalysis(): BidOpeningAnalysis =
        BidOpeningAnalysis(
            rule =
                BidOpeningRule(
                    baseAmount = requireNotNull(baseAmount),
                    lowerLimitRate = requireNotNull(lowerLimitRate),
                    aValue = requireNotNull(aValue),
                    pureConstructionCost = constructionCostInBaseAmount(),
                ),
            draw = ReservePriceDraw(reservePrices),
            plannedPrice = requireNotNull(plannedPrice),
            competitors = competitors(),
        )

    /**
     * 기초금액의 순공사원가가 없으면 개찰 뒤 공개된 예정가격 순공사원가에서 되돌려 구한다.
     *
     * 공개된 값은 `순공사원가 × 예정가격 ÷ 기초금액`을 원 단위로 올린 값이고 순공사원가는 정수다. 그 값이 나오는 정수 중 가장 큰 것을
     * 쓴다. 정수가 둘이라 하나로 정할 수 없을 때도 실제보다 1원까지만 높다.
     */
    private fun BidOpeningSourceReadModel.constructionCostInBaseAmount(): BigDecimal? =
        baseConstructionCost.takeIf { it.isPositive() }
            ?: plannedConstructionCost.takeIf { it.isPositive() }?.multiply(baseAmount)?.divide(plannedPrice, 0, RoundingMode.DOWN)

    private fun BigDecimal?.isPositive(): Boolean = this != null && signum() > 0

    private fun invalidInput(message: String): Nothing = throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, message)
}
