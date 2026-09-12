package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptClaimCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeAttemptPrepareCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrun.NaraCollectionRunPort
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseRenewalState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTargetStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType
import kr.co.mate.mate_api.global.config.properties.NaraRangeCollectionProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NaraRangeAttemptServiceTest {
    private val now = Instant.parse("2026-09-10T00:00:00Z")
    private val group =
        NaraCollectionCoverageGroup(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK, NaraBidNoticeQueryType.REGISTERED_AT)
    private val identity =
        NaraRangeAttemptTargetIdentity(
            1,
            2,
            NaraCollectionCoveragePlan(1, now.minusSeconds(1800), now, 100, setOf(group)),
            now.plusSeconds(86400),
        )
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.QUEUED, 3, true)
    private val prepared = NaraRangeAttemptBinding(3, identity, 1, "dag", "key", now, NaraRangeAttemptStatus.PREPARED, null)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val reservations = mock(NaraRangeReservationPort::class.java)
    private val runs = mock(NaraCollectionRunCreateUseCase::class.java)
    private val runLocks = mock(NaraCollectionRunPort::class.java)
    private val key = UUID.randomUUID()
    private val command = NaraRangeAttemptClaimCommand(1, 2, 3, "dag", key)

    private fun service(
        at: Instant = now,
        enabled: Boolean = true,
    ) = NaraRangeAttemptService(
        attempts,
        reservations,
        runs,
        runLocks,
        NaraRangeCollectionProperties(enabled = enabled),
        Clock.fixed(at, ZoneOffset.UTC),
    )

    private fun stored(
        state: NaraRangeAttemptTargetState = target,
        binding: NaraRangeAttemptBinding = prepared,
    ) {
        `when`(attempts.findTarget(2)).thenReturn(state)
        `when`(attempts.lockTarget(2)).thenReturn(state)
        `when`(attempts.lockAttempt(3)).thenReturn(binding)
    }

    @Test fun `prepare restores existing identity while disabled and queue expired`() {
        stored()
        val result = service(now.plusSeconds(864000), false).prepare(NaraRangeAttemptPrepareCommand(2))
        assertThat(result.attemptId).isEqualTo(3)
        assertThat(result.preparedAt).isEqualTo(now)
        assertThat(result.claimValidity).isEqualTo(NaraRangeClaimValidity.NOT_CLAIMED)
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `same claim restores fixed binding before disabled or expired checks`() {
        val claim = NaraRangeClaimBinding(key, 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 7L))
        stored(
            target.copy(status = NaraRangeTargetStatus.RUNNING),
            prepared.copy(
                status = NaraRangeAttemptStatus.CLAIMED,
                claim = claim,
                leaseRenewal = NaraRangeLeaseRenewalState(claim.leaseExpiresAt, 0, null, null),
            ),
        )
        val result = service(now.plusSeconds(90000), false).claim(command)
        assertThat(result.runId).isEqualTo(4)
        assertThat(result.claim!!.leaseExpiresAt).isEqualTo(now.plusSeconds(120))
        assertThat(result.claim!!.processingDeadlineAt).isEqualTo(now.plusSeconds(1800))
        assertThat(result.claimValidity).isEqualTo(NaraRangeClaimValidity.PROCESSING_DEADLINE_EXCEEDED)
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `different claim key cannot take over expired binding`() {
        stored(
            target.copy(status = NaraRangeTargetStatus.RUNNING),
            prepared.copy(
                status = NaraRangeAttemptStatus.CLAIMED,
                claim = NaraRangeClaimBinding(key, 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 0L)),
                leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(120), 0, null, null),
            ),
        )
        assertThat(
            assertThrows<MateException> { service(now.plusSeconds(90000)).claim(command.copy(claimKey = UUID.randomUUID())) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `changed immutable target after group lock is rejected before create`() {
        stored()
        `when`(
            attempts.lockTarget(2),
        ).thenReturn(target.copy(identity = identity.copy(coveragePlan = identity.coveragePlan.copy(pageSize = 200))))
        assertThat(
            assertThrows<MateException> { service().claim(command) }.errorCode,
        ).isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `wrong request or DAG cannot claim a stored attempt`() {
        stored()
        for (input in listOf(command.copy(requestId = 9), command.copy(dagRunId = "other"), command.copy(attemptId = 9))) {
            assertThat(
                assertThrows<MateException> { service().claim(input) }.errorCode,
            ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `stored attempt identity protects parent request queue and window even when both current reads agree`() {
        for (changed in listOf(
            identity.copy(requestId = 9),
            identity.copy(queueDeadlineAt = now.plusSeconds(999999)),
            identity.copy(coveragePlan = identity.coveragePlan.copy(windowStart = now.minusSeconds(1740))),
        )) {
            stored(target.copy(identity = changed))
            assertThat(assertThrows<MateException> { service().prepare(NaraRangeAttemptPrepareCommand(2)) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        }
        verifyNoInteractions(runs, runLocks)
    }

    @Test fun `new prepare is disabled and expired queue cannot create a run`() {
        stored(target.copy(currentAttemptId = null))
        assertThat(assertThrows<MateException> { service(enabled = false).prepare(NaraRangeAttemptPrepareCommand(2)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.DISABLED)
        assertThat(assertThrows<MateException> { service(identity.queueDeadlineAt).prepare(NaraRangeAttemptPrepareCommand(2)) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.QUEUE_DEADLINE_EXCEEDED)
        verifyNoInteractions(runs, runLocks)
    }
}
