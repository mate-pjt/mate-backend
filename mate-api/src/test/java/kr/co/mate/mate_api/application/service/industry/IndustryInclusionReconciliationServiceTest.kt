package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionBackfillPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitIndustryIndexResult
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class IndustryInclusionReconciliationServiceTest {
    private val selection = FakeSelectionPort()
    private val backfill = FakeBackfillPort()
    private val index = FakeIndexPort()
    private val service = IndustryInclusionReconciliationService(selection, backfill, index, FIXED_CLOCK)

    @Test
    @DisplayName("limit+1 후보 중 page cursor는 유지하고 잠금 뒤 stale 요구조건은 파생 데이터 갱신에서 제외한다")
    fun reconcile_pageContainsStaleCandidate_processesOnlyLatestAndKeepsCursorProgress() {
        val first = candidate(requirementId = 11L, sourcePayloadId = 101L, bidNoticeId = 1L)
        val stale = candidate(requirementId = 12L, sourcePayloadId = 102L, bidNoticeId = 2L)
        val lookahead = candidate(requirementId = 13L, sourcePayloadId = 103L, bidNoticeId = 3L)
        selection.candidates = listOf(first, stale, lookahead)
        selection.latest = listOf(first, stale.copy(sourcePayloadId = 999L))
        backfill.result = BidNoticeLicenseLimitInclusionSnapshotResult(1, 1, 0, updatedSnapshotCount = 2)

        val result = service.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = 10L, limit = 2))

        assertThat(selection.findArguments).containsExactly(10L to 3)
        assertThat(selection.lockedBidNoticeIds).containsExactly(1L, 2L)
        assertThat(selection.latestRequirementIds).containsExactly(11L, 12L)
        assertThat(backfill.commands.single().requirementIds).containsExactly(11L)
        assertThat(index.commands.single().bidNoticeIds).containsExactly(1L)
        assertThat(result.processedRequirementCount).isEqualTo(1)
        assertThat(result.updatedSnapshotCount).isEqualTo(2)
        assertThat(result.nextRequirementId).isEqualTo(12L)
        assertThat(result.hasMore).isTrue()
    }

    @Test
    @DisplayName("cursor 뒤 후보가 없으면 저장 port를 호출하지 않고 같은 cursor와 hasMore false를 반환한다")
    fun reconcile_emptyPage_returnsStableCursorWithoutWrites() {
        val result = service.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = 77L, limit = 200))

        assertThat(result.processedRequirementCount).isZero()
        assertThat(result.updatedSnapshotCount).isZero()
        assertThat(result.nextRequirementId).isEqualTo(77L)
        assertThat(result.hasMore).isFalse()
        assertThat(selection.lockedBidNoticeIds).isEmpty()
        assertThat(backfill.commands).isEmpty()
        assertThat(index.commands).isEmpty()
    }

    @Test
    @DisplayName("limit 1과 500 및 null cursor는 허용한다")
    fun reconcile_boundaryCommands_areAccepted() {
        service.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 1))
        service.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = 1L, limit = 500))

        assertThat(selection.findArguments).containsExactly(null to 2, 1L to 501)
    }

    @Test
    @DisplayName("0 이하 cursor와 범위 밖 limit은 C001로 저장 전에 거부한다")
    fun reconcile_invalidBoundaries_rejectsBeforeSelection() {
        listOf(
            IndustryInclusionReconciliationCommand(afterRequirementId = 0L, limit = 200),
            IndustryInclusionReconciliationCommand(afterRequirementId = -1L, limit = 200),
            IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 0),
            IndustryInclusionReconciliationCommand(afterRequirementId = null, limit = 501),
        ).forEach { command ->
            assertThatThrownBy { service.reconcile(command) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }

        assertThat(selection.findArguments).isEmpty()
    }

    private fun candidate(
        requirementId: Long,
        sourcePayloadId: Long,
        bidNoticeId: Long,
    ) = IndustryInclusionReconciliationCandidate(requirementId, sourcePayloadId, bidNoticeId)

    private class FakeSelectionPort : IndustryInclusionReconciliationSelectionPort {
        var candidates: List<IndustryInclusionReconciliationCandidate> = emptyList()
        var latest: List<IndustryInclusionReconciliationCandidate> = emptyList()
        val findArguments = mutableListOf<Pair<Long?, Int>>()
        val lockedBidNoticeIds = mutableListOf<Long>()
        val latestRequirementIds = mutableListOf<Long>()

        override fun findCandidates(
            afterRequirementId: Long?,
            limit: Int,
        ): List<IndustryInclusionReconciliationCandidate> {
            findArguments += afterRequirementId to limit
            return candidates
        }

        override fun lockBidNotices(bidNoticeIds: Collection<Long>) {
            lockedBidNoticeIds += bidNoticeIds
        }

        override fun findLatestCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
            latestRequirementIds += requirementIds
            return latest
        }
    }

    private class FakeBackfillPort : BidNoticeLicenseLimitInclusionBackfillPort {
        val commands = mutableListOf<BidNoticeLicenseLimitInclusionBackfillCommand>()
        var result = BidNoticeLicenseLimitInclusionSnapshotResult(0, 0, 0)

        override fun synchronize(command: BidNoticeLicenseLimitInclusionBackfillCommand): BidNoticeLicenseLimitInclusionSnapshotResult {
            commands += command
            return result
        }
    }

    private class FakeIndexPort : BidNoticeLicenseLimitIndustryIndexPort {
        val commands = mutableListOf<BidNoticeLicenseLimitIndustryIndexSyncCommand>()

        override fun synchronize(command: BidNoticeLicenseLimitIndustryIndexSyncCommand): BidNoticeLicenseLimitIndustryIndexResult {
            commands += command
            return BidNoticeLicenseLimitIndustryIndexResult(command.bidNoticeIds.size, 0)
        }

        override fun synchronize(command: BidNoticeLicenseLimitDerivedDataSyncCommand): BidNoticeLicenseLimitIndustryIndexResult =
            error("이 테스트에서 원문 기반 색인 동기화는 호출되지 않아야 합니다.")
    }

    private companion object {
        private val FIXED_CLOCK = Clock.fixed(Instant.parse("2026-08-14T03:00:00Z"), ZoneOffset.UTC)
    }
}
