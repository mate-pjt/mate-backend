package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrange.NaraRangeOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeAttemptPort
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetSnapshot
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeInitialTargetStorePort
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

/** 실제 application identity 검산을 실행한다. 최종 DB owner fence는 기존 integration이 담당한다. */
class NaraRangeOperationServiceTest {
    private val attempts = mock(NaraRangeAttemptPort::class.java)
    private val completion = mock(NaraCollectionRunOperationCompleteUseCase::class.java)
    private val failure = mock(NaraCollectionRunOperationFailureUseCase::class.java)
    private val snapshots = mock(NaraRangeInitialTargetStorePort::class.java)
    private val service = NaraRangeOperationService(attempts, completion, failure, snapshots)
    private val owner = NaraRangeWriteOwnership(3, 4, UUID.fromString("11000000-0000-4000-8000-000000000001"), 1)
    private val command = NaraRangeOperationCommand(1, 2, owner, NaraCollectionRunOperation.LICENSE_LIMIT)
    private val binding = mock(NaraRangeAttemptBinding::class.java)
    private val identity = mock(NaraRangeAttemptTargetIdentity::class.java)

    @BeforeEach fun setup() {
        `when`(attempts.findAttempt(3)).thenReturn(binding)
        `when`(binding.targetId).thenReturn(2)
        `when`(binding.targetIdentity).thenReturn(identity)
        `when`(identity.requestId).thenReturn(1)
    }

    @Test fun `failure forwards exact operation owner and safe error fields to existing failure boundary`() {
        val requested = NaraRangeOperationFailureCommand(command, "SOURCE_TIMEOUT", "bounded failure")
        val forwarded = NaraCollectionRunOperationFailureCommand(4, command.operation, requested.errorCode, requested.errorMessage, owner)
        val result = mock(NaraCollectionRunOperationFailureResult::class.java)
        `when`(failure.fail(forwarded)).thenReturn(result)
        assertThat(service.fail(requested)).isSameAs(result)
        verify(failure).fail(forwarded)
        verifyNoInteractions(completion, snapshots)
    }

    @Test fun `invalid identity missing attempt and foreign request target reject before any lifecycle write`() {
        for (bad in listOf(
            command.copy(requestId = 0),
            command.copy(targetId = 0),
            command.copy(ownership = owner.copy(attemptId = 0)),
            command.copy(ownership = owner.copy(runId = 0)),
            command.copy(ownership = owner.copy(generation = 0)),
        )) {
            assertThat(assertThrows<MateException> { service.fail(NaraRangeOperationFailureCommand(bad, "ERR", "failure")) }.errorCode)
                .isEqualTo(NaraRangeCollectionErrorCode.INVALID_INPUT)
        }
        `when`(attempts.findAttempt(3)).thenReturn(null)
        assertThat(assertThrows<MateException> { service.complete(command) }.errorCode).isEqualTo(NaraRangeCollectionErrorCode.NOT_FOUND)
        `when`(attempts.findAttempt(3)).thenReturn(binding)
        for (bad in listOf(command.copy(requestId = 9), command.copy(targetId = 9))) {
            assertThat(
                assertThrows<MateException> { service.complete(bad) }.errorCode,
            ).isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        }
        verifyNoInteractions(completion, failure, snapshots)
    }

    @Test fun `base needs both explicit zero snapshots and rejects missing or blocked A selection`() {
        val base = command.copy(operation = NaraCollectionRunOperation.BASE_AMOUNT)
        val zero = NaraRangeInitialTargetSnapshot(OffsetDateTime.parse("2026-09-01T00:00:00Z"), 0, 0, 0, emptyList())
        assertThat(assertThrows<MateException> { service.complete(base) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        `when`(snapshots.find(4, "BASE_AMOUNT")).thenReturn(zero)
        assertThat(assertThrows<MateException> { service.complete(base) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        `when`(snapshots.find(4, "A_VALUE")).thenReturn(zero.copy(noticeCount = 1, blockedNoticeCount = 1))
        assertThat(assertThrows<MateException> { service.complete(base) }.errorCode)
            .isEqualTo(NaraRangeCollectionErrorCode.CLAIM_CONFLICT)
        verifyNoInteractions(completion)
        `when`(snapshots.find(4, "A_VALUE")).thenReturn(zero)
        val forwarded = NaraCollectionRunOperationCompleteCommand(4, base.operation, owner)
        val result = mock(NaraCollectionRunOperationCompleteResult::class.java)
        `when`(completion.complete(forwarded)).thenReturn(result)
        assertThat(service.complete(base)).isSameAs(result)
        verify(completion).complete(forwarded)
    }
}
