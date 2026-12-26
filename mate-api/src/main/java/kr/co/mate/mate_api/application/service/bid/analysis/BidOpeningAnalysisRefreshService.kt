package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisRefreshUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceRangePolicy
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime

/** 계산할 차례인 개찰을 읽어 공고 상세와 같은 방법으로 계산하고 저장한다. */
@Service
class BidOpeningAnalysisRefreshService(
    private val store: BidOpeningAnalysisStorePort,
    private val reader: BidOpeningAnalysisReader,
    private val clock: Clock,
) : BidOpeningAnalysisRefreshUseCase,
    BidOpeningAnalysisProgressUseCase {
    /** 배우는 작업이 함께 읽으므로 두 값을 한 번에 바꾼다. 저장하지 않으므로 서버를 다시 켜면 처음에 한 번 모두 확인한다. */
    @Volatile
    private var progress = Progress()

    private class Progress(
        /** 모든 개찰을 확인해 계산을 마친 날 */
        val allCheckedOn: LocalDate? = null,
        /** 지난번에 계산하거나 저장하지 못한 회차. 결과가 오래전에 바뀐 회차도 다음 새벽까지 미루지 않고 바로 다시 고른다. */
        val failedResultIds: Set<Long> = emptySet(),
    )

    override fun refreshDue(): Int {
        val now = OffsetDateTime.now(clock)
        val today = now.toDailyWorkDate()
        val changedSince = if (progress.allCheckedOn == today) now.minusHours(CHANGED_HOURS) else null
        store.clearWithdrawn(now, changedSince)
        val openings = store.findDue(now, changedSince, progress.failedResultIds, BATCH_SIZE)
        val (saved, failed) = openings.partition { refresh(it, now) }
        // 한 묶음을 다 채웠으면 아직 남은 개찰이 있을 수 있어 다음에 모두 확인한다.
        progress = Progress(today.takeIf { openings.size < BATCH_SIZE }, failed.map { it.bidResultId }.toSet())
        return saved.size
    }

    override fun isAllCheckedToday(): Boolean =
        progress.let { it.allCheckedOn == OffsetDateTime.now(clock).toDailyWorkDate() && it.failedResultIds.size < MAX_FAILED }

    /** 하나 때문에 나머지 회차가 밀리지 않게 여기서 멈춘다. */
    private fun refresh(
        opening: DueBidOpeningReadModel,
        analyzedAt: OffsetDateTime,
    ): Boolean =
        try {
            val reading = reader.read(BidOpeningQuery(opening.bidNoticeId, opening.bidResultId))
            store.save(commandOf(opening, reading, analyzedAt))
            true
        } catch (exception: RuntimeException) {
            AppLog.error(log, "BID_OPENING_ANALYSIS_FAILED", "개찰을 계산해 저장하지 못했습니다. bidResultId=${opening.bidResultId}", exception)
            false
        }

    private fun commandOf(
        opening: DueBidOpeningReadModel,
        reading: BidOpeningReading,
        analyzedAt: OffsetDateTime,
    ): BidOpeningAnalysisSaveCommand =
        when (reading) {
            is BidOpeningReading.Unavailable ->
                BidOpeningAnalysisSaveCommand(opening, reading.status, reading.competitors.map { it.toBidder() }, null, analyzedAt)
            is BidOpeningReading.Available -> {
                val (participants, companies) = reading.analysis.standingsByAmount().unzip()
                BidOpeningAnalysisSaveCommand(
                    opening = opening,
                    status = BidOpeningAnalysisStatus.AVAILABLE,
                    bidders = participants.map { it.toBidder() },
                    calculation = calculationOf(reading.analysis, companies),
                    analyzedAt = analyzedAt,
                )
            }
        }

    private fun calculationOf(
        analysis: BidOpeningAnalysis,
        companies: List<BidOpeningCompanyResult>,
    ): BidOpeningAnalysisSaveCommand.Calculation {
        val reservePrices = analysis.reservePriceDraw().reservePrices
        return BidOpeningAnalysisSaveCommand.Calculation(
            baseAmount = analysis.rule.baseAmount,
            aValue = analysis.rule.aValue,
            plannedPriceRate = analysis.plannedPriceRate,
            reservePriceRange = ReservePriceRangePolicy.infer(reservePrices.map { it.rate }),
            drawnNumbers = reservePrices.filter { it.isDrawn }.map { it.number }.takeIf { it.size == ReservePriceDraw.DRAWN_COUNT },
            companies = companies,
        )
    }

    private fun Participant.toBidder() = BidOpeningAnalysisSaveCommand.Bidder(businessNumber, companyName)

    private companion object {
        /** 한 번에 몇 분 안에 끝나는 양이다. 처음 배포한 뒤에는 이만큼씩 나눠 지난 개찰을 채운다. */
        const val BATCH_SIZE = 3_000

        /** 참여 업체와 예비가격은 개찰 결과보다 30분쯤 늦게 저장되기도 하므로 넉넉히 거슬러 본다. */
        const val CHANGED_HOURS = 3L

        /** 계산에 실패한 개찰이 이만큼 쌓이면 자료가 모자란 것으로 본다. 늘 실패하는 몇 건 때문에 배우는 일이 멈추지는 않게 한다. */
        const val MAX_FAILED = 500
        private val log = LoggerFactory.getLogger(BidOpeningAnalysisRefreshService::class.java)
    }
}
