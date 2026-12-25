package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScoringUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidForecastOutcomeStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueForecastOutcomeReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidForecastOutcomeSaveCommand
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 실제 업체들의 금액은 그대로 두고 AI 투찰가를 한 곳 더 넣어, 공고 상세와 같은 방법으로 결과를 계산한다. */
@Service
class BidForecastScoringService(
    private val outcomes: BidForecastOutcomeStorePort,
    private val openings: BidOpeningAnalysisReader,
    private val clock: Clock,
) : BidForecastScoringUseCase {
    override fun scoreDue(): Int {
        val now = OffsetDateTime.now(clock)
        return outcomes.findDue(BATCH_SIZE).count { score(it, now) }
    }

    /** 저장하지 못한 회차는 다음 실행에서 다시 고른다. 원본이 바뀌어 이제 계산할 수 없는 회차는 개찰 계산을 고칠 때까지 기다린다. */
    private fun score(
        opening: DueForecastOutcomeReadModel,
        evaluatedAt: OffsetDateTime,
    ): Boolean =
        try {
            val reading = openings.read(BidOpeningQuery(opening.bidNoticeId, opening.bidResultId))
            if (reading is BidOpeningReading.Available) {
                val bidAmount = reading.analysis.rule.bidAmountAt(opening.recommendedRate)
                val outcome = reading.analysis.amountOutcome(bidAmount, replacedAmount = null)
                outcomes.save(BidForecastOutcomeSaveCommand(opening.bidResultId, outcome, evaluatedAt))
            }
            reading is BidOpeningReading.Available
        } catch (exception: RuntimeException) {
            AppLog.error(
                log,
                "BID_FORECAST_SCORING_FAILED",
                "AI 투찰가를 개찰에 넣어 보지 못했습니다. bidResultId=${opening.bidResultId}",
                exception,
            )
            false
        }

    private companion object {
        /** 개찰 계산과 같은 묶음으로 나눠 지난 개찰을 채운다. */
        const val BATCH_SIZE = 3_000
        private val log = LoggerFactory.getLogger(BidForecastScoringService::class.java)
    }
}
