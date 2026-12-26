package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourcePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.service.bid.publication.BidNoticeUserPublicationGuard
import kr.co.mate.mate_api.domain.bidanalysis.BidOpeningRule
import kr.co.mate.mate_api.domain.bidanalysis.BidPriceCompetitorPolicy
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode

/** 개찰 회차를 읽어, 계산할 수 있으면 분석을 만들고 없으면 이유를 고른다. */
@Component
class BidOpeningAnalysisReader(
    private val sourcePort: BidOpeningSourcePort,
    private val publicationGuard: BidNoticeUserPublicationGuard,
) {
    /**
     * 회차를 읽고 계산할 수 있는지 판단한다.
     *
     * @param query 공고와 그 공고의 개찰 결과 회차
     * @return 계산할 수 없는 회차는 이유와 가격으로 겨룬 업체만 담는다.
     * @throws MateException ID가 양수가 아니면 입력 오류, 공개된 공고의 회차가 아니면 조회 대상 없음
     */
    internal fun read(query: BidOpeningQuery): BidOpeningReading {
        val source = load(query)
        source.missingReason()?.let { return BidOpeningReading.Unavailable(it, source.competitors()) }
        val analysis = source.toAnalysis()
        return if (analysis.matchesOpeningResult(announced = source.participants.filter { it.openingRank == 1 })) {
            BidOpeningReading.Available(analysis, analysis.rule.copy(pureConstructionCost = source.baseConstructionCost))
        } else {
            BidOpeningReading.Unavailable(BidOpeningAnalysisStatus.RESULT_MISMATCH, source.competitors())
        }
    }

    /**
     * 계산할 수 있는 회차의 분석만 돌려준다.
     *
     * @param query 공고와 그 공고의 개찰 결과 회차
     * @return 회차 하나의 분석
     * @throws MateException [read]와 같은 오류이고, 계산할 수 없는 회차도 조회 대상 없음
     */
    internal fun readAvailable(query: BidOpeningQuery): BidOpeningAnalysis =
        when (val reading = read(query)) {
            is BidOpeningReading.Available -> reading.analysis
            is BidOpeningReading.Unavailable ->
                throw MateException(
                    GlobalErrorCode.RESOURCE_NOT_FOUND,
                    "계산할 수 없는 개찰 결과입니다. id=${query.bidResultId}, status=${reading.status}",
                )
        }

    private fun load(query: BidOpeningQuery): BidOpeningSourceReadModel {
        if (query.bidNoticeId <= 0 || query.bidResultId <= 0) {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "공고 ID와 개찰 결과 ID는 양수여야 합니다.")
        }
        publicationGuard.requirePublished(query.bidNoticeId)
        return sourcePort.find(query.bidNoticeId, query.bidResultId)
            ?: throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "개찰 결과를 찾을 수 없습니다. id=${query.bidResultId}")
    }

    /** 계산에 필요한 값 중 가장 먼저 빠지거나 잘못된 것을 고른다. 모두 있으면 null이다. */
    private fun BidOpeningSourceReadModel.missingReason(): BidOpeningAnalysisStatus? =
        when {
            !hasPlannedPrice() -> BidOpeningAnalysisStatus.RESERVE_PRICE_MISSING
            competitors().isEmpty() -> BidOpeningAnalysisStatus.PARTICIPANT_MISSING
            !lowerLimitRate.isPositive() -> BidOpeningAnalysisStatus.LOWER_LIMIT_MISSING
            aValue == null -> BidOpeningAnalysisStatus.A_VALUE_UNKNOWN
            hasScatteredReservePrices() -> BidOpeningAnalysisStatus.RESULT_MISMATCH
            else -> null
        }

    private fun BidOpeningSourceReadModel.hasPlannedPrice(): Boolean =
        reservePrices.size == ReservePriceDraw.RESERVE_PRICE_COUNT && baseAmount.isPositive() && plannedPrice.isPositive()

    /** 예비가격은 기초금액의 위아래 몇 % 안에서 정한다. 기초금액만큼 벌어졌다면 잘못된 자료이고, 0.1%p 구간도 끝없이 늘어나 계산하지 않는다. */
    private fun BidOpeningSourceReadModel.hasScatteredReservePrices(): Boolean =
        reservePrices.maxOf { it.price } - reservePrices.minOf { it.price } >= requireNotNull(baseAmount)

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
            reservePrices = reservePrices,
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
}

/** 회차를 계산할 수 있는지에 따라 분석이나 이유 중 하나를 담는다. */
internal sealed interface BidOpeningReading {
    data class Available(
        val analysis: BidOpeningAnalysis,
        /** 투찰할 때 알 수 있던 조건. 개찰 뒤에야 공개된 순공사원가는 넣지 않는다. */
        val ruleBeforeOpening: BidOpeningRule,
    ) : BidOpeningReading

    /** status는 AVAILABLE이 아니다. */
    data class Unavailable(
        val status: BidOpeningAnalysisStatus,
        val competitors: List<Participant>,
    ) : BidOpeningReading
}
