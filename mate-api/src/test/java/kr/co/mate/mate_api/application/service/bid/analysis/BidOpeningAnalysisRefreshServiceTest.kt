package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisProgress
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultChunk
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection.Changed
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidResultSelection.Chunk
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand.Bidder
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class BidOpeningAnalysisRefreshServiceTest {
    private var now = NOW

    @Test
    fun `계산한 개찰은 낮은 금액부터 업체와 결과를 같은 순서로 저장한다`() {
        val participants =
            listOf(
                Participant(3, "라", null, BigDecimal("95000000"), "정상", "0000000004"),
                Participant(2, "다", null, BigDecimal("95000000"), "정상", "0000000003"),
                Participant(null, "가", null, BigDecimal("90000000"), "낙찰하한선 미달", "0000000001"),
                Participant(1, "나", null, BigDecimal("90900000"), "정상", "0000000002"),
                Participant(null, "서류 미제출", null, BigDecimal("91000000"), "서류미제출", "0000000005"),
            )
        val store = RecordingStore(listOf(DUE))

        val savedCount = service(store, BidOpeningSample.SOURCE.copy(participants = participants)).refreshDue()

        assertThat(savedCount).isEqualTo(1)
        val saved = store.saved.single()
        assertThat(saved.opening).isEqualTo(DUE)
        assertThat(saved.status).isEqualTo(BidOpeningAnalysisStatus.AVAILABLE)
        assertThat(saved.analyzedAt).isEqualTo(NOW)
        assertThat(saved.bidders)
            .containsExactly(Bidder("0000000001", "가"), Bidder("0000000002", "나"), Bidder("0000000003", "다"), Bidder("0000000004", "라"))
        val calculation = requireNotNull(saved.calculation)
        assertThat(calculation.companies.map { it.companyName }).containsExactly("가", "나", "다", "라")
        // 1억 원이 뽑히는 1,001가지에서는 가, 1억 100만 원이 뽑히는 364가지에서는 나가 1순위다.
        assertThat(calculation.companies.map { it.combinationCount }).containsExactly(1001, 364, 0, 0)
        assertThat(calculation.companies.map { it.sameAmountCompanyCount }).containsExactly(1, 1, 2, 2)
        assertThat(calculation.baseAmount).isEqualByComparingTo("100000000")
        assertThat(calculation.aValue).isEqualByComparingTo("0")
        assertThat(calculation.plannedPriceRate).isEqualByComparingTo("101")
        assertThat(calculation.drawnNumbers).containsExactly(12, 13, 14, 15)
        // 가장 바깥 예비가격이 104%라 ±2%나 ±3%로 만든 예비가격이 아니다.
        assertThat(calculation.reservePriceRange).isNull()
    }

    @Test
    fun `계산할 수 없는 개찰은 이유와 가격으로 겨룬 업체만 남긴다`() {
        val store = RecordingStore(listOf(DUE))

        service(store, BidOpeningSample.SOURCE.copy(aValue = null)).refreshDue()

        val saved = store.saved.single()
        assertThat(saved.status).isEqualTo(BidOpeningAnalysisStatus.A_VALUE_UNKNOWN)
        assertThat(saved.calculation).isNull()
        assertThat(saved.bidders.map { it.companyName }).containsExactly("너무 낮음", "가", "나", "다")
    }

    @Test
    fun `번호가 네 개 모두 공개되지 않으면 뽑힌 번호를 비워 둔다`() {
        val reservePrices = BidOpeningSample.SOURCE.reservePrices.map { it.copy(isDrawn = it.number == 15) }
        val store = RecordingStore(listOf(DUE))

        service(store, BidOpeningSample.SOURCE.copy(reservePrices = reservePrices)).refreshDue()

        assertThat(requireNotNull(store.saved.single().calculation).drawnNumbers).isNull()
    }

    @Test
    fun `한 개찰을 저장하지 못해도 나머지는 계속하고 저장한 수만 센다`() {
        val store = RecordingStore(listOf(DUE.copy(bidResultId = FAILING_RESULT_ID), DUE))

        val savedCount = service(store, BidOpeningSample.SOURCE).refreshDue()

        assertThat(savedCount).isEqualTo(1)
        assertThat(store.saved.map { it.opening.bidResultId }).containsExactly(DUE.bidResultId)
    }

    @Test
    fun `저장하지 못한 개찰은 결과가 오래전에 바뀌었어도 저장할 때까지 다음에 다시 고른다`() {
        val store = RecordingStore(listOf(DUE.copy(bidResultId = FAILING_RESULT_ID), DUE))
        val service = service(store, BidOpeningSample.SOURCE)
        service.refreshDue()
        service.refreshDue()
        store.canSaveAll = true
        service.refreshDue()
        service.refreshDue()

        assertThat(store.changes.map { it.retryResultIds })
            .containsExactly(emptySet(), setOf(FAILING_RESULT_ID), setOf(FAILING_RESULT_ID), emptySet())
    }

    @Test
    fun `모든 개찰은 하루에 한 번 새벽 4시부터 묶음으로 나눠 확인한다`() {
        val store = RecordingStore(emptyList(), lastResultId = 7_000)
        val service = service(store, BidOpeningSample.SOURCE)
        val nextDawn = OffsetDateTime.parse("2026-12-25T19:00:00Z")

        repeat(5) { service.refreshDue() }
        now = nextDawn.minusSeconds(1)
        service.refreshDue()
        assertThat(store.chunks).containsExactly(Chunk(0, 3_000), Chunk(3_000, 6_000), Chunk(6_000, 7_000))

        store.chunks.clear()
        now = nextDawn
        service.refreshDue()
        assertThat(store.chunks).containsExactly(Chunk(0, 3_000))
    }

    @Test
    fun `하루에 다 확인하지 못하면 날이 바뀌어도 이어서 확인하고 마친 다음 날 처음부터 다시 확인한다`() {
        val store = RecordingStore(emptyList(), lastResultId = 7_000)
        val service = service(store, BidOpeningSample.SOURCE)
        val nextDawn = OffsetDateTime.parse("2026-12-25T19:00:00Z")
        service.refreshDue()

        now = nextDawn
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isFalse()
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isTrue()

        now = nextDawn.plusDays(1)
        service.refreshDue()
        assertThat(store.chunks).containsExactly(Chunk(0, 3_000), Chunk(3_000, 6_000), Chunk(6_000, 7_000), Chunk(0, 3_000))
    }

    @Test
    fun `다 확인한 뒤 바뀐 개찰이 한 묶음을 채운 채 날이 바뀌어도 처음부터 다시 확인한다`() {
        val store = RecordingStore(emptyList(), lastResultId = 1)
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        val nextDawn = OffsetDateTime.parse("2026-12-25T19:00:00Z")
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isTrue()

        store.due = List(3_000) { DUE }
        now = nextDawn.minusMinutes(10)
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isFalse()

        now = nextDawn
        service.refreshDue()
        assertThat(store.chunks).containsExactly(Chunk(0, 1), Chunk(0, 1))
    }

    @Test
    fun `바뀐 개찰이 남은 채 전체 확인을 마치면 저장하는 사이에 물어도 다 확인했다고 알려 주지 않는다`() {
        val store = RecordingStore(emptyList(), lastResultId = 3_001)
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        service.refreshDue()
        store.due = List(3_000) { DUE }
        val answers = mutableListOf<Boolean>()
        store.aroundSaveProgress = { answers += service.isAllCheckedToday() }

        service.refreshDue()

        assertThat(answers).containsExactly(false, false)
    }

    @Test
    fun `서버를 다시 켠 뒤 500건을 계산하지 못하면 저장하는 사이에 물어도 다 확인했다고 알려 주지 않는다`() {
        val store = RecordingStore(emptyList())
        service(store, BidOpeningSample.SOURCE).refreshDue()
        val restarted = service(store, BidOpeningSample.SOURCE)
        store.due = List(500) { DUE.copy(bidResultId = FIRST_FAILING_RESULT_ID + it) }
        val answers = mutableListOf<Boolean>()
        store.aroundSaveProgress = { answers += restarted.isAllCheckedToday() }

        restarted.refreshDue()

        assertThat(answers).containsExactly(false, false)
    }

    @Test
    fun `서버를 다시 켜면 마지막 확인 세 시간 전부터 바뀐 개찰과 남은 묶음만 이어서 확인한다`() {
        val store = RecordingStore(emptyList(), lastResultId = 7_000)
        service(store, BidOpeningSample.SOURCE).refreshDue()
        store.changes.clear()
        store.chunks.clear()

        now = NOW.plusHours(5)
        service(store, BidOpeningSample.SOURCE).refreshDue()

        assertThat(store.changes).containsExactly(Changed(NOW.minusHours(3), emptySet()))
        assertThat(store.chunks).containsExactly(Chunk(3_000, 6_000))
    }

    @Test
    fun `나눠 확인한 묶음의 개찰도 저장하고 실패하면 다음에 다시 고른다`() {
        val store = RecordingStore(emptyList(), lastResultId = 7_000)
        store.dueInChunks = listOf(DUE.copy(bidResultId = FAILING_RESULT_ID), DUE)
        val service = service(store, BidOpeningSample.SOURCE)

        assertThat(service.refreshDue()).isEqualTo(1)
        service.refreshDue()

        assertThat(store.saved.map { it.opening.bidResultId }).containsExactly(DUE.bidResultId)
        assertThat(store.changes.last().retryResultIds).containsExactly(FAILING_RESULT_ID)
    }

    @Test
    fun `바뀐 개찰이 많아 이번에 고르지 못한 실패 회차는 다음에 다시 고른다`() {
        val store = RecordingStore(listOf(DUE.copy(bidResultId = FAILING_RESULT_ID)))
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        service.refreshDue()
        store.due = List(3_000) { DUE }
        service.refreshDue()
        store.due = emptyList()
        repeat(2) { service.refreshDue() }

        assertThat(store.changes.map { it.retryResultIds })
            .containsExactly(emptySet(), setOf(FAILING_RESULT_ID), setOf(FAILING_RESULT_ID), emptySet())
    }

    @Test
    fun `바뀐 개찰이 한 묶음을 다 채우면 다음에도 같은 때부터 확인한다`() {
        val store = RecordingStore(List(3_000) { DUE })
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        service.refreshDue()
        store.due = listOf(DUE)
        now = NOW.plusMinutes(10)
        service.refreshDue()
        now = NOW.plusMinutes(20)
        service.refreshDue()

        assertThat(store.changes.map { it.since }).containsExactly(NOW.minusHours(3), NOW.minusHours(3), NOW.minusMinutes(170))
    }

    @Test
    fun `모든 개찰을 확인해 계산을 마친 뒤부터 다음 새벽 4시까지만 오늘 다 확인했다고 알려 준다`() {
        val store = RecordingStore(List(3_000) { DUE }, lastResultId = 1)
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        assertThat(service.isAllCheckedToday()).isFalse()

        // 묶음은 하나뿐이지만 바뀐 개찰이 더 남아 있을 수 있다.
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isFalse()

        store.due = listOf(DUE)
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isTrue()

        now = OffsetDateTime.parse("2026-12-25T18:59:59Z")
        assertThat(service.isAllCheckedToday()).isTrue()
        now = now.plusSeconds(1)
        assertThat(service.isAllCheckedToday()).isFalse()
    }

    @Test
    fun `서버를 다시 켜면 바뀐 개찰을 한 번 확인할 때까지 오늘 다 확인했다고 알려 주지 않는다`() {
        val store = RecordingStore(emptyList())
        service(store, BidOpeningSample.SOURCE).refreshDue()

        val restarted = service(store, BidOpeningSample.SOURCE)
        store.canFind = false
        assertThrows<IllegalStateException> { restarted.refreshDue() }
        assertThat(restarted.isAllCheckedToday()).isFalse()

        store.canFind = true
        restarted.refreshDue()
        assertThat(restarted.isAllCheckedToday()).isTrue()
    }

    @Test
    fun `마지막 묶음을 고른 뒤 저장된 회차는 이번 묶음에 넣지 않고 전체 확인을 끝낸다`() {
        val store = RecordingStore(emptyList(), lastResultId = 2_999)
        store.savedAfterChunk = 2
        val service = service(store, BidOpeningSample.SOURCE)

        repeat(2) { service.refreshDue() }

        assertThat(store.chunks).containsExactly(Chunk(0, 2_999))
        assertThat(service.isAllCheckedToday()).isTrue()
    }

    @Test
    fun `묶음을 고른 뒤 앞 번호가 늦게 저장돼 한 묶음보다 많아져도 모두 확인한다`() {
        val store = RecordingStore(emptyList(), lastResultId = 3_001)
        // 처음에는 3,001번까지 2,999건이었는데, 조회할 때는 늦게 저장된 두 건이 앞 번호에 끼어 3,001건이다.
        store.countBeforeLateSave = 2_999
        store.dueInChunks = List(3_001) { DUE.copy(bidResultId = it + 1L) }
        store.canSaveAll = true
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))

        assertThat(service.refreshDue()).isEqualTo(3_001)
        assertThat(store.saved.map { it.opening.bidResultId }).contains(1, 3_001)
        assertThat(service.isAllCheckedToday()).isTrue()
    }

    @Test
    fun `계산에 실패해 다시 할 개찰이 500건 아래로 줄어야 오늘 다 확인했다고 알려 준다`() {
        val store = RecordingStore(List(500) { DUE.copy(bidResultId = FIRST_FAILING_RESULT_ID + it) })
        val service = service(store, BidOpeningSample.SOURCE)
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isFalse()

        store.due = store.due.drop(1)
        service.refreshDue()
        assertThat(service.isAllCheckedToday()).isTrue()
    }

    private fun service(
        store: BidOpeningAnalysisStorePort,
        source: BidOpeningSourceReadModel,
    ) = BidOpeningAnalysisRefreshService(store, BidOpeningSample.reader(source), MovingClock())

    private inner class RecordingStore(
        var due: List<DueBidOpeningReadModel>,
        /** 회차 번호는 1부터 이 번호까지 빈틈없이 있다. */
        private var lastResultId: Long = 0,
    ) : BidOpeningAnalysisStorePort {
        val saved = mutableListOf<BidOpeningAnalysisSaveCommand>()

        /** 실행할 때마다 확인한, 결과가 바뀐 개찰의 범위 */
        val changes = mutableListOf<Changed>()

        /** 모든 개찰을 나눠 확인한 묶음 */
        val chunks = mutableListOf<Chunk>()
        var savedAfterChunk = 0L

        /** 앞 번호가 늦게 저장되기 전에 센 회차 수. null이면 번호가 빈틈없다. */
        var countBeforeLateSave: Int? = null
        var dueInChunks = emptyList<DueBidOpeningReadModel>()
        var canSaveAll = false
        var canFind = true

        /** 진행 상태를 저장하기 직전과 직후에 다른 작업이 끼어드는 것을 흉내 낸다. */
        var aroundSaveProgress: () -> Unit = {}
        private var progress: BidOpeningAnalysisProgress? = null
        private var cleared: BidResultSelection? = null

        override fun clearWithdrawn(
            now: OffsetDateTime,
            selection: BidResultSelection,
        ) {
            assertThat(now).isEqualTo(this@BidOpeningAnalysisRefreshServiceTest.now)
            cleared = selection
        }

        override fun findDue(
            now: OffsetDateTime,
            selection: BidResultSelection,
            limit: Int?,
        ): List<DueBidOpeningReadModel> {
            // 볼 수 없게 된 회차를 먼저 비우고, 같은 범위에서 지금까지 열린 개찰만 찾는다.
            assertThat(now).isEqualTo(this@BidOpeningAnalysisRefreshServiceTest.now)
            assertThat(selection).isEqualTo(cleared)
            check(canFind) { "조회 실패" }
            return when (selection) {
                is Changed -> due.take(limit ?: due.size).also { changes += selection }
                is Chunk ->
                    dueInChunks
                        .filter { it.bidResultId > selection.after && it.bidResultId <= selection.upTo }
                        .let { found ->
                            found.take(
                                limit ?: found.size,
                            )
                        }.also {
                            chunks +=
                                selection
                        }
            }
        }

        override fun findNextChunk(
            resultId: Long,
            size: Int,
        ): BidResultChunk? {
            countBeforeLateSave?.let { return BidResultChunk(lastResultId, it) }
            val last = minOf(resultId + size, lastResultId)
            // 묶음을 고른 뒤에 수집이 새 회차를 저장해도 이번 묶음에는 들지 않는다.
            lastResultId += savedAfterChunk
            return BidResultChunk(last, (last - resultId).toInt()).takeIf { it.resultCount > 0 }
        }

        override fun findProgress(): BidOpeningAnalysisProgress? = progress

        override fun saveProgress(progress: BidOpeningAnalysisProgress) {
            aroundSaveProgress()
            this.progress = progress
            aroundSaveProgress()
        }

        override fun save(command: BidOpeningAnalysisSaveCommand) {
            check(canSaveAll || command.opening.bidResultId.let { it != FAILING_RESULT_ID && it < FIRST_FAILING_RESULT_ID }) { "저장 실패" }
            saved += command
        }
    }

    private inner class MovingClock : Clock() {
        override fun instant(): Instant = now.toInstant()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId): Clock = this
    }

    private companion object {
        const val FAILING_RESULT_ID = 99L

        /** 이 번호부터는 모두 저장에 실패한다. */
        const val FIRST_FAILING_RESULT_ID = 1_000L
        private val NOW = OffsetDateTime.parse("2026-12-25T00:00:00Z")
        private val DUE =
            DueBidOpeningReadModel(
                bidNoticeId = BidOpeningSample.QUERY.bidNoticeId,
                bidResultId = BidOpeningSample.QUERY.bidResultId,
                bidType = BidType.CONSTRUCTION,
                agencyName = "합성시",
                openedAt = NOW.minusHours(1),
                regionName = null,
                sourceUpdatedAt = NOW.minusMinutes(5),
                sourceVersion = BigDecimal.ONE,
            )
    }
}
