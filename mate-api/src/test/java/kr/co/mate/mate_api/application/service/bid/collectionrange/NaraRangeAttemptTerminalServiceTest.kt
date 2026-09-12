package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageGroupResult
import kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoverageResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptTerminalCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationState
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptTerminalPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeDetailReadPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.command.NaraCollectionRunOperationFailureSaveCommand
import kr.co.mate.mate_api.application.service.bid.collectioncoverage.NaraCollectionCoverageService
import kr.co.mate.mate_api.application.service.bid.collectionrun.NaraCollectionRunOperationPublicationCoordinator
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageCheck
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageStatus
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCoverageInterval
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalFailureKind
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEvent
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangePolicyEventType
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalGroupResult
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** 오케스트레이션·분류 단위 검증이다. 실제 publication/DB rollback은 별도 integration에서 증명한다. */
class NaraRangeAttemptTerminalServiceTest {
    private val now = Instant.parse("2026-09-11T00:00:00Z")
    private val registered =
        NaraCollectionCoverageGroup(
            NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            NaraBidNoticeQueryType.REGISTERED_AT,
        )
    private val changed = registered.copy(queryType = NaraBidNoticeQueryType.CHANGED_AT)
    private val goods = registered.copy(sourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_THNG)
    private val plan = NaraCollectionCoveragePlan(1, now.minusSeconds(1800), now, 100, setOf(registered, changed, goods))
    private val identity = NaraRangeAttemptTargetIdentity(1, 2, plan, now.plusSeconds(86400))
    private val owner = NaraRangeWriteOwnership(3, 4, UUID.fromString("11000000-0000-4000-8000-000000000001"), 1)
    private val claim =
        NaraRangeClaimBinding(
            owner.claimKey,
            1,
            4,
            now,
            now.plusSeconds(120),
            now.plusSeconds(1800),
            plan.expectedGroups.associateWith { 0L },
        )
    private val binding = NaraRangeAttemptBinding(3, identity, 1, "dag", "run", now, NaraRangeAttemptStatus.CLAIMED, claim)
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.RUNNING, 3, true)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val reservations = mock(NaraRangeReservationPort::class.java)
    private val terminals = mock(NaraRangeAttemptTerminalPort::class.java)
    private val fence = mock(NaraRangeWriteFenceService::class.java)
    private val coverage = mock(NaraCollectionCoverageService::class.java)
    private val publication = mock(NaraCollectionRunOperationPublicationCoordinator::class.java)
    private val context = mock(NaraRangeLockedWriteContext::class.java)
    private val details = mock(NaraRangeDetailReadPort::class.java)
    private val service =
        NaraRangeAttemptTerminalService(
            attempts,
            reservations,
            terminals,
            fence,
            coverage,
            publication,
            Clock.fixed(now, ZoneOffset.UTC),
            details,
        )
    private var saved: NaraRangeAttemptTerminal? = null
    private var events = emptyList<NaraRangePolicyEvent>()

    @BeforeEach fun setup() {
        `when`(attempts.findAttempt(3)).thenReturn(binding)
        `when`(attempts.lockTarget(2)).thenReturn(target)
        `when`(attempts.lockAttempt(3, 2)).thenReturn(binding)
        `when`(attempts.policyWatermarks(plan.expectedGroups)).thenReturn(plan.expectedGroups.associateWith { 0L })
        `when`(fence.beginForRun(4, owner)).thenReturn(context)
        `when`(terminals.policyHistory(plan)).thenReturn(emptyList())
        `when`(terminals.verifiedGroups(4)).thenReturn(emptySet())
        `when`(terminals.terminalFailureGroups(4)).thenReturn(emptySet())
        `when`(coverage.assess(4)).thenReturn(assessment())
        doAnswer { invocation ->
            saved = invocation.getArgument(0)
            saved
        }.`when`(terminals).saveReceipt(Mockito.any(NaraRangeAttemptTerminal::class.java) ?: receipt())
        doAnswer { invocation ->
            events = invocation.getArgument(0)
            null
        }.`when`(terminals).saveEvents(Mockito.anyList())
    }

    @Test fun `same typed report replays before fence and never publishes again`() {
        val receipt = receipt()
        `when`(terminals.findReceipt(3)).thenReturn(receipt)
        val result = service.terminate(command())
        assertThat(result.replay).isTrue()
        assertThat(result.receipt).isEqualTo(receipt)
        verifyNoInteractions(fence, publication, coverage)
        assertThat(
            assertThrows<MateException> {
                service.terminate(command().copy(outcome = NaraRangeTerminalOutcome.SUCCEEDED))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
    }

    @Test fun `verified failed and unconfirmed mixture preserves success without charging unknown group`() {
        `when`(terminals.verifiedGroups(4)).thenReturn(setOf(registered))
        val result = service.terminate(command(listOf(sourceFailure(changed))))
        assertThat(result.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.NEEDS_REVIEW)
        assertThat(result.receipt.groups.associate { it.group to it.outcome }).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                registered to NaraRangeTerminalGroupOutcome.VERIFIED,
                changed to NaraRangeTerminalGroupOutcome.SOURCE_FAILED,
                goods to NaraRangeTerminalGroupOutcome.UNCONFIRMED,
            ),
        )
        assertThat(events.map { it.group to it.type }).containsExactlyInAnyOrder(
            registered to NaraRangePolicyEventType.VERIFIED_SUCCESS,
            changed to NaraRangePolicyEventType.FAILED,
        )
        assertThat(
            result.receipt.groups
                .single { it.group == goods }
                .maxConsecutiveFailureCount,
        ).isZero()
        verify(fence).verifyAfterTerminal(context, result.receipt)
    }

    @Test fun `fourth actual failure stops while third retains original bounded backoff`() {
        for (previous in listOf(2, 3)) {
            val history =
                (1..previous).flatMap { number ->
                    plan.expectedGroups.map { group ->
                        NaraRangePolicyEvent(
                            "$group-$number",
                            number.toLong(),
                            group,
                            NaraCoverageInterval(plan.windowStart, plan.windowEndExclusive),
                            NaraRangePolicyEventType.FAILED,
                            now.minusSeconds(86400L * (previous - number + 1)),
                            100L + number,
                        )
                    }
                }
            `when`(terminals.policyHistory(plan)).thenReturn(history)
            `when`(attempts.policyWatermarks(plan.expectedGroups)).thenReturn(plan.expectedGroups.associateWith { previous.toLong() })
            val result = service.terminate(command(plan.expectedGroups.map(::sourceFailure)))
            assertThat(result.receipt.groups.map { it.maxConsecutiveFailureCount }).containsOnly(previous + 1)
            if (previous == 2) {
                assertThat(result.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.RETRY_WAIT)
                assertThat(result.receipt.groups.map { it.nextEligibleAt }).containsOnly(now.plusSeconds(7200))
            } else {
                assertThat(result.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.NEEDS_REVIEW)
                assertThat(result.receipt.groups.map { it.nextEligibleAt }).containsOnlyNulls()
            }
        }
    }

    @Test fun `failed report followed by all verified throws runtime conflict before terminal history writes`() {
        `when`(terminals.verifiedGroups(4)).thenReturn(plan.expectedGroups)
        assertThat(assertThrows<MateException> { service.terminate(command()) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        assertThat(Mockito.mockingDetails(publication).invocations.map { it.method.name }).containsExactly("failAndProject")
        assertThat(events).isEmpty()
        assertThat(saved).isNull()
    }

    @Test fun `normalization failure needs complete query invalid normalization and actual terminal job`() {
        val report = command(listOf(NaraRangeFinalGroupFailure(registered, NaraRangeFinalFailureKind.NORMALIZATION_FAILED)))
        assertThat(assertThrows<MateException> { service.terminate(report) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        `when`(coverage.assess(4)).thenReturn(assessment(NaraCollectionCoverageCheck.COMPLETE, NaraCollectionCoverageCheck.INVALID))
        assertThrows<MateException> { service.terminate(report) }
        `when`(terminals.terminalFailureGroups(4)).thenReturn(setOf(registered))
        assertThat(
            service
                .terminate(report)
                .receipt.groups
                .single { it.group == registered }
                .outcome,
        ).isEqualTo(NaraRangeTerminalGroupOutcome.NORMALIZATION_FAILED)
    }

    @Test fun `invalid owner duplicate report and foreign context never reach publication`() {
        val reports = listOf(sourceFailure(registered), sourceFailure(registered))
        assertThat(assertThrows<MateException> { service.terminate(command(reports)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        assertThrows<MateException> { service.terminate(command().copy(targetId = 99)) }
        assertThrows<MateException> { service.terminate(command().copy(ownership = owner.copy(generation = 2))) }
        verifyNoInteractions(publication)
    }

    @Test fun `details success requires every registered operation complete without republishing LIST`() {
        val states = detailStates()
        Mockito.`when`(details.operations(4)).thenReturn(states)
        val result = service.terminate(command().copy(outcome = NaraRangeTerminalOutcome.SUCCEEDED))
        assertThat(result.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.SUCCEEDED)
        assertThat(result.receipt.groups.map { it.outcome }).containsOnly(NaraRangeTerminalGroupOutcome.VERIFIED)
        verifyNoInteractions(publication)
        verify(fence).verifyAfterTerminal(context, result.receipt)
    }

    @Test fun `details failure closes only pending running stages and preserves verified LIST groups`() {
        val normal = detailStates()
        val states =
            normal.map {
                when (it.operation) {
                    NaraCollectionRunOperation.LICENSE_LIMIT ->
                        it.copy(status = NaraCollectionRunOperationStatus.FAILED)
                    NaraCollectionRunOperation.BASE_AMOUNT ->
                        it.copy(status = NaraCollectionRunOperationStatus.RUNNING)
                    NaraCollectionRunOperation.BID_RESULT ->
                        it.copy(status = NaraCollectionRunOperationStatus.PENDING)
                    else -> it
                }
            }
        val closed =
            states.map {
                if (it.status in
                    setOf(
                        NaraCollectionRunOperationStatus.RUNNING,
                        NaraCollectionRunOperationStatus.PENDING,
                    )
                ) {
                    it.copy(status = NaraCollectionRunOperationStatus.FAILED)
                } else {
                    it
                }
            }
        `when`(details.operations(4)).thenReturn(states, closed)
        val result = service.terminate(command())
        val writes =
            Mockito.mockingDetails(publication).invocations.map {
                it.getArgument<NaraCollectionRunOperationFailureSaveCommand>(0)
            }
        assertThat(writes.map { it.operation }).containsExactly(
            NaraCollectionRunOperation.BASE_AMOUNT,
            NaraCollectionRunOperation.BID_RESULT,
        )
        assertThat(writes.map { it.collectionRunId }).containsOnly(4L)
        assertThat(result.receipt.targetStatus).isEqualTo(NaraRangeTargetStatus.NEEDS_REVIEW)
        assertThat(result.receipt.groups.map { it.outcome }).containsOnly(NaraRangeTerminalGroupOutcome.VERIFIED)
    }

    @Test fun `details rejects omitted stage false success and false failure without terminal writes`() {
        val states = detailStates()
        `when`(details.operations(4)).thenReturn(states.dropLast(1))
        assertThat(assertThrows<MateException> { service.terminate(command()) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        `when`(details.operations(4)).thenReturn(
            states.mapIndexed { index, state ->
                if (index == 1) state.copy(status = NaraCollectionRunOperationStatus.FAILED) else state
            },
        )
        assertThat(
            assertThrows<MateException> {
                service.terminate(command().copy(outcome = NaraRangeTerminalOutcome.SUCCEEDED))
            }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        `when`(details.operations(4)).thenReturn(states)
        assertThat(assertThrows<MateException> { service.terminate(command()) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        verifyNoInteractions(publication)
        assertThat(saved).isNull()
        assertThat(events).isEmpty()
    }

    private fun detailStates(): List<NaraRangeOperationState> {
        val profile = NaraRangeCollectionProfile.LIST_WITH_DETAILS
        val detailIdentity = identity.copy(collectionProfile = profile)
        val detailBinding = binding.copy(targetIdentity = detailIdentity)
        `when`(attempts.findAttempt(3)).thenReturn(detailBinding)
        `when`(attempts.lockAttempt(3, 2)).thenReturn(detailBinding)
        `when`(attempts.lockTarget(2)).thenReturn(target.copy(identity = detailIdentity))
        `when`(fence.beginForAttemptEnd(4, owner)).thenReturn(context)
        `when`(terminals.verifiedGroups(4)).thenReturn(plan.expectedGroups)
        return profile.expectedOperations(plan.expectedGroups.map { it.sourceOperation.bidType }.toSet()).map {
            NaraRangeOperationState(
                it,
                NaraCollectionRunOperationStatus.COMPLETED,
            )
        }
    }

    private fun command(failures: List<NaraRangeFinalGroupFailure> = emptyList()) =
        NaraRangeAttemptTerminalCommand(1, 2, owner, NaraRangeTerminalOutcome.FAILED, failures)

    private fun sourceFailure(group: NaraCollectionCoverageGroup) =
        NaraRangeFinalGroupFailure(group, NaraRangeFinalFailureKind.SOURCE_RETRIES_EXHAUSTED)

    private fun receipt() =
        NaraRangeAttemptTerminal(
            1,
            2,
            owner,
            NaraRangeTerminalOutcome.FAILED,
            emptyList(),
            now,
            NaraRangeTargetStatus.NEEDS_REVIEW,
            plan.expectedGroups.map {
                NaraRangeTerminalGroupResult(it, NaraRangeTerminalGroupOutcome.UNCONFIRMED, 0, null)
            },
        )

    private fun assessment(
        query: NaraCollectionCoverageCheck = NaraCollectionCoverageCheck.PENDING,
        normalization: NaraCollectionCoverageCheck = NaraCollectionCoverageCheck.PENDING,
    ) = NaraCollectionCoverageResult(
        NaraCollectionCoverageStatus.PENDING,
        query,
        normalization,
        null,
        now.atOffset(ZoneOffset.UTC),
        null,
        plan.expectedGroups.map {
            NaraCollectionCoverageGroupResult(it.sourceOperation, it.queryType, query, normalization, null, null, 0, null)
        },
    )
}
