package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.input.industry.command.IndustryInclusionReconciliationCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitFinalIndustryAssemblyPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitInclusionBackfillPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitIndustryIndexPort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.BidNoticeLicenseLimitReconciliationStorePort
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitDerivedDataSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitInclusionBackfillCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitIndustryIndexSyncCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitInclusionSnapshotResult
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitIndustryIndexResult
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationCandidate
import kr.co.mate.mate_api.application.port.out.industry.IndustryInclusionReconciliationSelectionPort
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitFinalIndustryFingerprint
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource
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
    private val assembly = FakeAssemblyPort()
    private val store = FakeStorePort()
    private val index = FakeIndexPort()
    private val service =
        IndustryInclusionReconciliationService(
            selection,
            backfill,
            assembly,
            IndustryInclusionReconciliationPlanner(BidNoticeLicenseLimitFinalIndustryFingerprint()),
            store,
            index,
            FIXED_CLOCK,
        )

    @Test
    @DisplayName("limit+1 후보 중 page cursor는 유지하고 잠금 뒤 stale 요구조건은 파생 데이터 갱신에서 제외한다")
    fun reconcile_pageContainsStaleCandidate_processesOnlyLatestAndKeepsCursorProgress() {
        val first = candidate(requirementId = 11L, sourcePayloadId = 101L, bidNoticeId = 1L)
        val stale = candidate(requirementId = 12L, sourcePayloadId = 102L, bidNoticeId = 2L)
        val lookahead = candidate(requirementId = 13L, sourcePayloadId = 103L, bidNoticeId = 3L)
        selection.candidates = listOf(first, stale, lookahead)
        selection.latest = listOf(first, stale.copy(sourcePayloadId = 999L))
        selection.currentSourceRequirements = listOf(first, first.copy(requirementId = 14L))
        assembly.result = mapOf(1L to listOf(industry()))
        backfill.result = BidNoticeLicenseLimitInclusionSnapshotResult(1, 1, 0, updatedSnapshotCount = 2)

        val result = service.reconcile(IndustryInclusionReconciliationCommand(afterRequirementId = 10L, limit = 2))

        assertThat(selection.findArguments).containsExactly(10L to 3)
        assertThat(selection.lockedBidNoticeIds).containsExactly(1L, 2L)
        assertThat(selection.latestRequirementIds).containsExactly(11L, 12L)
        assertThat(selection.currentSourceNoticeIds).containsExactly(1L)
        assertThat(backfill.commands.single().requirementIds).containsExactly(11L, 14L)
        assertThat(assembly.arguments.single()).containsExactlyEntriesOf(mapOf(1L to 101L))
        assertThat(
            store.commands
                .single()
                .entries
                .single()
                .bidNoticeId,
        ).isEqualTo(1L)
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
        assertThat(store.commands).isEmpty()
        assertThat(index.commands).isEmpty()
    }

    @Test
    @DisplayName("잠금 뒤 publication checkpoint가 바뀌면 page cursor만 진행하고 어떤 파생 값도 쓰지 않는다")
    fun reconcile_publicationChangedAfterSelection_skipsWithoutWrites() {
        val selected = candidate(11L, 101L, 1L)
        selection.candidates = listOf(selected)
        selection.latest = listOf(selected.copy(finalIndustryFingerprint = "b".repeat(64)))

        val result = service.reconcile(IndustryInclusionReconciliationCommand(null, 1))

        assertThat(result.processedRequirementCount).isZero()
        assertThat(result.nextRequirementId).isEqualTo(11L)
        assertThat(backfill.commands).isEmpty()
        assertThat(assembly.arguments).isEmpty()
        assertThat(store.commands).isEmpty()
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

    @Test
    @DisplayName("재계산 source는 양수 게시 identity, 정렬된 유일 요구조건, 64자 fingerprint만 허용한다")
    fun reconciliationSource_invalidPublicationIdentity_rejects() {
        val invalidSources =
            listOf(
                "bidNoticeId 0" to { reconciliationSource(bidNoticeId = 0L) },
                "sourcePayloadId 0" to { reconciliationSource(sourcePayloadId = 0L) },
                "collectionRunId 0" to { reconciliationSource(collectionRunId = 0L) },
                "empty requirements" to { reconciliationSource(requirementIds = emptyList()) },
                "unsorted requirements" to { reconciliationSource(requirementIds = listOf(12L, 11L)) },
                "duplicate requirements" to { reconciliationSource(requirementIds = listOf(11L, 11L)) },
                "non-positive requirement" to { reconciliationSource(requirementIds = listOf(0L)) },
                "empty fingerprint" to { reconciliationSource(finalIndustryFingerprint = "") },
                "63-char fingerprint" to { reconciliationSource(finalIndustryFingerprint = "a".repeat(63)) },
                "65-char fingerprint" to { reconciliationSource(finalIndustryFingerprint = "a".repeat(65)) },
            )

        invalidSources.forEach { (case, create) ->
            assertThatThrownBy { create() }
                .describedAs(case)
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun reconcile_multipleSelectedSources_expandsAllBeforeAssembly() {
        val first = candidate(11, 101, 1).copy(selectedSourceCount = 2, selectedSourcePayloadIds = setOf(101, 102))
        val second = first.copy(requirementId = 12, sourcePayloadId = 102)
        selection.candidates = listOf(first, second)
        selection.latest = listOf(first)
        selection.currentSourceRequirements = listOf(first, second)
        assembly.result = mapOf(1L to listOf(industry()))

        val result = service.reconcile(IndustryInclusionReconciliationCommand(null, 1))

        assertThat(result.processedRequirementCount).isEqualTo(1)
        assertThat(result.hasMore).isTrue()
        assertThat(backfill.commands.single().requirementIds).containsExactly(11, 12)
        assertThat(assembly.sourceSetArguments.single()).isEqualTo(mapOf(1L to setOf(101L, 102L)))
        assertThat(
            store.commands
                .single()
                .entries
                .single()
                .expectedSelectedSourcePayloadIds,
        ).containsExactlyInAnyOrder(101, 102)
    }

    @Test
    fun reconcile_selectedPageHierarchyMissing_failsBeforeWrites() {
        val first = candidate(11, 101, 1).copy(selectedSourceCount = 2, selectedSourcePayloadIds = setOf(101, 102))
        selection.candidates = listOf(first)
        selection.latest = listOf(first)
        selection.currentSourceRequirements = listOf(first)

        assertThatThrownBy { service.reconcile(IndustryInclusionReconciliationCommand(null, 1)) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(backfill.commands).isEmpty()
        assertThat(store.commands).isEmpty()
    }

    @Test
    fun reconcile_selectedSetChangesWithSameRepresentative_skipsWithoutWrites() {
        val first = candidate(11, 101, 1).copy(selectedSourceCount = 2, selectedSourcePayloadIds = setOf(101, 102))
        selection.candidates = listOf(first)
        selection.latest = listOf(first.copy(selectedSourcePayloadIds = setOf(101, 103)))

        val result = service.reconcile(IndustryInclusionReconciliationCommand(null, 1))

        assertThat(result.processedRequirementCount).isZero()
        assertThat(backfill.commands).isEmpty()
        assertThat(store.commands).isEmpty()
    }

    private fun candidate(
        requirementId: Long,
        sourcePayloadId: Long,
        bidNoticeId: Long,
    ) = IndustryInclusionReconciliationCandidate(
        requirementId = requirementId,
        sourcePayloadId = sourcePayloadId,
        bidNoticeId = bidNoticeId,
        collectionRunId = 201L,
        finalIndustryFingerprint = "a".repeat(64),
    )

    private fun reconciliationSource(
        bidNoticeId: Long = 1L,
        sourcePayloadId: Long = 101L,
        collectionRunId: Long = 201L,
        finalIndustryFingerprint: String? = "a".repeat(64),
        requirementIds: List<Long> = listOf(11L),
    ) = IndustryInclusionReconciliationSource(
        bidNoticeId = bidNoticeId,
        sourcePayloadId = sourcePayloadId,
        collectionRunId = collectionRunId,
        finalIndustryFingerprint = finalIndustryFingerprint,
        requirementIds = requirementIds,
    )

    private fun industry() =
        BidNoticeLicenseLimitFinalIndustry(
            industryKey = "code:5246",
            industryId = 1L,
            industryCode = "5246",
            industryName = "식품판매업",
            mappedToMaster = true,
            referenceStatus = BidNoticeIndustryReferenceStatus.ACTIVE,
            sources = setOf(BidNoticeIndustrySource.NOTICE_API),
            displayOrder = 1,
        )

    private class FakeSelectionPort : IndustryInclusionReconciliationSelectionPort {
        var candidates: List<IndustryInclusionReconciliationCandidate> = emptyList()
        var latest: List<IndustryInclusionReconciliationCandidate> = emptyList()
        var currentSourceRequirements: List<IndustryInclusionReconciliationCandidate> = emptyList()
        val findArguments = mutableListOf<Pair<Long?, Int>>()
        val lockedBidNoticeIds = mutableListOf<Long>()
        val latestRequirementIds = mutableListOf<Long>()
        val currentSourceNoticeIds = mutableListOf<Long>()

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

        override fun findCurrentCandidates(requirementIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
            latestRequirementIds += requirementIds
            return latest
        }

        override fun findCurrentSourceRequirements(bidNoticeIds: Collection<Long>): List<IndustryInclusionReconciliationCandidate> {
            currentSourceNoticeIds += bidNoticeIds
            return currentSourceRequirements
        }
    }

    private class FakeAssemblyPort : BidNoticeLicenseLimitFinalIndustryAssemblyPort {
        var result: Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> = emptyMap()
        val arguments = mutableListOf<Map<Long, Long>>()
        val sourceSetArguments = mutableListOf<Map<Long, Set<Long>>>()

        override fun readSources(sourcePayloadIdsByNoticeId: Map<Long, Set<Long>>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> {
            sourceSetArguments += sourcePayloadIdsByNoticeId
            if (sourcePayloadIdsByNoticeId.values.all { it.size == 1 }) {
                arguments +=
                    sourcePayloadIdsByNoticeId.mapValues { it.value.single() }
            }
            return result
        }

        override fun read(sourcePayloadIdByNoticeId: Map<Long, Long>): Map<Long, List<BidNoticeLicenseLimitFinalIndustry>> {
            arguments += sourcePayloadIdByNoticeId
            return result
        }
    }

    private class FakeStorePort : BidNoticeLicenseLimitReconciliationStorePort {
        val commands = mutableListOf<BidNoticeLicenseLimitReconciliationStoreCommand>()

        override fun store(
            command: BidNoticeLicenseLimitReconciliationStoreCommand,
            reconciledAt: java.time.OffsetDateTime,
        ) {
            commands += command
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
