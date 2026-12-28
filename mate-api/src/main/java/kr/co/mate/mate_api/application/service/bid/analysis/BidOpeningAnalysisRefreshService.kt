package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisProgressUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisRefreshUseCase
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningCompanyResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningQuery
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisProgress
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceDraw
import kr.co.mate.mate_api.domain.bidanalysis.ReservePriceRangePolicy
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.OffsetDateTime

/** 계산할 차례인 개찰을 읽어 공고 상세와 같은 방법으로 계산하고 저장한다. */
@Service
class BidOpeningAnalysisRefreshService(
    private val store: BidOpeningAnalysisStorePort,
    private val reader: BidOpeningAnalysisReader,
    private val clock: Clock,
) : BidOpeningAnalysisRefreshUseCase,
    BidOpeningAnalysisProgressUseCase {
    /** 가장 최근 실행에서 바뀐 개찰을 남김없이 확인했는지. 저장하지 않으므로 다시 켜면 꺼져 있던 동안 바뀐 개찰부터 확인한다. */
    @Volatile
    private var areChangesChecked = false

    /**
     * 평소에는 지난번 뒤로 결과가 바뀐 개찰만 확인한다. 다른 자료만 바뀐 개찰까지 찾는 전체 확인은 하루에 한 번, 새벽 4시부터 실행할
     * 때마다 한 묶음씩 나눠 하고, 하루에 못 마치면 다음 날 이어서 한다. 한 번에 지난 개찰을 모두 읽으면 그동안 다른 조회가 느려진다.
     */
    override fun refreshDue(): Int {
        val now = OffsetDateTime.now(clock)
        val today = now.toDailyWorkDate()
        val last = store.findProgress() ?: BidOpeningAnalysisProgress(now, today, NOTHING_CHECKED, isFullCheckDone = false, emptySet())
        val changed =
            check(BidResultSelection.Changed(last.changesCheckedAt.minusHours(LATE_SAVE_HOURS), last.failedResultIds), now, BATCH_SIZE)

        // 다 마친 뒤에 날이 바뀌었을 때만 처음부터 다시 한다. 하루에 못 마쳤으면 이어서 해야 개찰이 늘어도 언젠가 끝난다.
        val isNewCheck = last.isFullCheckDone && last.fullCheckDate != today
        val isDone = last.isFullCheckDone && !isNewCheck
        val checkedResultId = if (isNewCheck) NOTHING_CHECKED else last.fullCheckedResultId
        val nextChunk = if (isDone) null else store.findNextChunk(checkedResultId, BATCH_SIZE)
        // 묶음은 번호로 범위를 정했으니 모두 확인한다. 고른 뒤에 앞 번호가 늦게 저장돼 몇 건 늘어도 밀리는 회차가 없다.
        val chunk = nextChunk?.let { check(BidResultSelection.Chunk(checkedResultId, it.lastResultId), now, limit = null) }
        // 한 묶음을 다 채우지 못하면 마지막 묶음이다. 그 뒤에 생긴 회차는 바뀐 개찰로 확인하므로 기다리지 않고 끝낸다.
        val isLastChunk = nextChunk == null || nextChunk.resultCount < BATCH_SIZE

        // 한 묶음을 다 채웠으면 바뀐 개찰이 더 남아 있을 수 있어, 다음에도 같은 때부터 확인한다. 이번에 고르지 못한 실패 회차도 남긴다.
        val areChangesLeft = changed.dueResultIds.size == BATCH_SIZE
        val unselectedResultIds = if (areChangesLeft) last.failedResultIds - changed.dueResultIds.toSet() else emptySet()
        // 배우는 작업이 사이에 끼어들어도 바뀐 개찰이 남은 것을 놓치지 않게, 진행 상태를 저장하기 전에 바꾼다.
        areChangesChecked = !areChangesLeft
        store.saveProgress(
            BidOpeningAnalysisProgress(
                changesCheckedAt = if (areChangesLeft) last.changesCheckedAt else now,
                fullCheckDate = today,
                fullCheckedResultId = nextChunk?.lastResultId ?: checkedResultId,
                isFullCheckDone = isLastChunk,
                failedResultIds = changed.failedResultIds + chunk?.failedResultIds.orEmpty() + unselectedResultIds,
            ),
        )
        return changed.savedCount + (chunk?.savedCount ?: 0)
    }

    /** 바뀐 개찰이 더 남아 있거나 서버를 켠 뒤 아직 확인하지 않았으면, 전에 다 확인했어도 기다리게 한다. */
    override fun isAllCheckedToday(): Boolean {
        // 저장할 때와 반대 순서로 읽어야 새 진행 상태를 보고 옛 areChangesChecked를 믿는 일이 없다.
        val progress = store.findProgress() ?: return false
        return areChangesChecked &&
            progress.isFullCheckDone &&
            progress.fullCheckDate == OffsetDateTime.now(clock).toDailyWorkDate() &&
            progress.failedResultIds.size < MAX_FAILED
    }

    private class Checked(
        val dueResultIds: List<Long>,
        val failedResultIds: Set<Long>,
    ) {
        val savedCount = dueResultIds.size - failedResultIds.size
    }

    private fun check(
        selection: BidResultSelection,
        now: OffsetDateTime,
        limit: Int?,
    ): Checked {
        store.clearWithdrawn(now, selection)
        val openings = store.findDue(now, selection, limit)
        val failed = openings.filterNot { refresh(it, now) }
        return Checked(openings.map { it.bidResultId }, failed.map { it.bidResultId }.toSet())
    }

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
        /** 한 번에 몇 분 안에 계산하는 양이다. 모든 개찰을 확인할 때도 이만큼씩 나눠, 다른 조회가 기다리지 않게 한다. */
        const val BATCH_SIZE = 3_000

        /** 참여 업체와 예비가격은 개찰 결과보다 30분쯤 늦게 저장되기도 하므로 넉넉히 거슬러 본다. */
        const val LATE_SAVE_HOURS = 3L

        /** 계산에 실패한 개찰이 이만큼 쌓이면 자료가 모자란 것으로 본다. 늘 실패하는 몇 건 때문에 배우는 일이 멈추지는 않게 한다. */
        const val MAX_FAILED = 500

        /** 회차 번호는 1부터다. */
        const val NOTHING_CHECKED = 0L
        private val log = LoggerFactory.getLogger(BidOpeningAnalysisRefreshService::class.java)
    }
}
