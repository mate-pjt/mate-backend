package kr.co.mate.mate_api.application.service.bid.analysis

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidOpeningAnalysisStatus
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningAnalysisStorePort
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.BidOpeningSourceReadModel.Participant
import kr.co.mate.mate_api.application.port.out.bid.analysis.DueBidOpeningReadModel
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.analysis.command.BidOpeningAnalysisSaveCommand.Bidder
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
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
    fun `처음과 새벽 4시가 지난 뒤에만 개찰을 모두 확인하고, 평소에는 세 시간 안에 결과가 바뀐 개찰만 확인한다`() {
        val store = RecordingStore(listOf(DUE))
        val service = service(store, BidOpeningSample.SOURCE)
        val nextDawn = OffsetDateTime.parse("2026-12-25T19:00:00Z")

        for (time in listOf(NOW, NOW.plusMinutes(10), nextDawn.minusSeconds(1), nextDawn, nextDawn.plusMinutes(10))) {
            now = time
            service.refreshDue()
        }

        assertThat(store.checkedSince)
            .containsExactly(null, NOW.minusMinutes(170), nextDawn.minusSeconds(1).minusHours(3), null, nextDawn.minusMinutes(170))
    }

    @Test
    fun `계산할 개찰이 한 묶음을 다 채우면 남은 개찰이 없을 때까지 모두 확인한다`() {
        val store = RecordingStore(List(3_000) { DUE })
        val service = service(store, BidOpeningSample.SOURCE.copy(aValue = null))
        service.refreshDue()
        service.refreshDue()
        store.due = listOf(DUE)
        service.refreshDue()
        service.refreshDue()

        assertThat(store.checkedSince).containsExactly(null, null, null, NOW.minusHours(3))
    }

    private fun service(
        store: BidOpeningAnalysisStorePort,
        source: BidOpeningSourceReadModel,
    ) = BidOpeningAnalysisRefreshService(store, BidOpeningSample.reader(source), MovingClock())

    private inner class RecordingStore(
        var due: List<DueBidOpeningReadModel>,
    ) : BidOpeningAnalysisStorePort {
        val saved = mutableListOf<BidOpeningAnalysisSaveCommand>()

        /** 실행할 때마다 언제부터 바뀐 개찰을 확인했는지. null이면 모두 확인했다. */
        val checkedSince = mutableListOf<OffsetDateTime?>()

        override fun clearWithdrawn(
            now: OffsetDateTime,
            changedSince: OffsetDateTime?,
        ) {
            assertThat(now).isEqualTo(this@BidOpeningAnalysisRefreshServiceTest.now)
            checkedSince += changedSince
        }

        override fun findDue(
            now: OffsetDateTime,
            changedSince: OffsetDateTime?,
            limit: Int,
        ): List<DueBidOpeningReadModel> {
            // 볼 수 없게 된 회차를 먼저 비우고, 같은 범위에서 지금까지 열린 개찰만 찾는다.
            assertThat(now).isEqualTo(this@BidOpeningAnalysisRefreshServiceTest.now)
            assertThat(changedSince).isEqualTo(checkedSince.last())
            return due.take(limit)
        }

        override fun save(command: BidOpeningAnalysisSaveCommand) {
            check(command.opening.bidResultId != FAILING_RESULT_ID) { "저장 실패" }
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
