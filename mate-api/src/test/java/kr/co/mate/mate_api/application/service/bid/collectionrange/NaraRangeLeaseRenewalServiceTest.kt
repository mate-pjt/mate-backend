package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeLeaseRenewalCommand
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeReservationPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.command.NaraRangeLeaseRenewSaveCommand
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeLeaseCurrentValidity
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
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class NaraRangeLeaseRenewalServiceTest {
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
    private val key = UUID.randomUUID()
    private val renewalKey = UUID.randomUUID()
    private val claim = NaraRangeClaimBinding(key, 1, 4, now, now.plusSeconds(120), now.plusSeconds(1800), mapOf(group to 0L))
    private val target = NaraRangeAttemptTargetState(identity, NaraRangeTargetStatus.RUNNING, 3, true)
    private val binding = NaraRangeAttemptBinding(3, identity, 1, "dag", "run", now, NaraRangeAttemptStatus.CLAIMED, claim)
    private val input = NaraRangeLeaseRenewalCommand(1, 2, 3, "dag", key, 1, 1, renewalKey)
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val reservations = mock(NaraRangeReservationPort::class.java)

    private fun service(
        at: Instant = now.plusSeconds(60),
        enabled: Boolean = true,
    ) = NaraRangeLeaseRenewalService(
        attempts,
        reservations,
        NaraRangeCollectionProperties(enabled = enabled),
        Clock.fixed(at, ZoneOffset.UTC),
    )

    private fun stored(
        value: NaraRangeAttemptBinding = binding,
        state: NaraRangeAttemptTargetState = target,
    ) {
        `when`(attempts.findTarget(2)).thenReturn(state)
        `when`(attempts.lockTarget(2)).thenReturn(state)
        `when`(attempts.lockAttempt(3, 2)).thenReturn(value)
    }

    @Test fun `new renewal saves next sequence with immutable claim and original hard deadline`() {
        stored()
        val saved = binding.copy(leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(180), 1, renewalKey, now.plusSeconds(60)))
        `when`(attempts.lockAttempt(3, 2)).thenReturn(binding, saved)
        val result = service().renew(input)
        verify(attempts).renewLease(
            NaraRangeLeaseRenewSaveCommand(
                3,
                key,
                1,
                0,
                now.plusSeconds(120),
                1,
                renewalKey,
                now.plusSeconds(60),
                now.plusSeconds(180),
            ),
        )
        assertThat(result.replay).isFalse()
        assertThat(result.currentValidity).isEqualTo(NaraRangeLeaseCurrentValidity.VALID)
        assertThat(result.grantedLeaseExpiresAt).isEqualTo(now.plusSeconds(180))
        assertThat(saved.claim).isEqualTo(claim)
    }

    @Test fun `exact last replay precedes disabled inactive reset and expired checks`() {
        val saved = binding.copy(leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(180), 1, renewalKey, now.plusSeconds(60)))
        stored(saved, target.copy(allGroupsHeld = false, requestActive = false))
        `when`(attempts.hasResetAfterClaim(saved)).thenReturn(true)
        val result = service(now.plusSeconds(3600), false).renew(input)
        assertThat(result.replay).isTrue()
        assertThat(result.grantedAt).isEqualTo(now.plusSeconds(60))
        assertThat(result.grantedLeaseExpiresAt).isEqualTo(now.plusSeconds(180))
        assertThat(result.currentValidity).isEqualTo(NaraRangeLeaseCurrentValidity.INACTIVE)
        assertThat(
            org.mockito.Mockito
                .mockingDetails(attempts)
                .invocations
                .none { it.method.name == "renewLease" },
        ).isTrue()
    }

    @Test fun `new expired reset or inactive renewal is not writable`() {
        for (kind in listOf("expiry", "reset", "inactive")) {
            stored(state = target.copy(allGroupsHeld = kind != "inactive"))
            `when`(attempts.hasResetAfterClaim(binding)).thenReturn(kind == "reset")
            val at = if (kind == "expiry") now.plusSeconds(120) else now.plusSeconds(60)
            assertThat(assertThrows<MateException> { service(at).renew(input) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.LEASE_NOT_RENEWABLE)
        }
    }

    @Test fun `wrong identity and stale sequence cannot restore another response`() {
        stored(binding.copy(leaseRenewal = NaraRangeLeaseRenewalState(now.plusSeconds(180), 1, renewalKey, now.plusSeconds(60))))
        for (command in listOf(
            input.copy(requestId = 99),
            input.copy(dagRunId = "other"),
            input.copy(claimKey = UUID.randomUUID()),
            input.copy(generation = 2),
            input.copy(attemptId = 9),
        )) {
            assertThat(assertThrows<MateException> { service().renew(command) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        verify(attempts, never()).lockAttempt(9, null)
        for (command in listOf(input.copy(renewalKey = UUID.randomUUID()), input.copy(renewalSequence = 3))) {
            assertThat(assertThrows<MateException> { service().renew(command) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.RENEWAL_CONFLICT)
        }
    }

    @Test fun `target mutation under group lock and copied binding without current lease fail closed`() {
        stored()
        `when`(attempts.lockTarget(2)).thenReturn(target.copy(identity = identity.copy(queueDeadlineAt = now.plusSeconds(90000))))
        assertThat(assertThrows<MateException> { service().renew(input) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
        stored(binding.copy(leaseRenewal = null))
        assertThat(assertThrows<MateException> { service().renew(input) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.INVALID_HISTORY)
    }
}
