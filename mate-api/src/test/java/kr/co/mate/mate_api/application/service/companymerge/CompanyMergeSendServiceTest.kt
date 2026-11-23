package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeSendPersistencePort
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyMergeSendServiceTest {
    private val persistence = mock(CompanyMergeSendPersistencePort::class.java)
    private val queries = mock(GetCompanyMergeCaseUseCase::class.java)
    private val now = OffsetDateTime.parse("2026-11-22T12:00:00Z")
    private val service = CompanyMergeSendService(persistence, queries, Clock.fixed(now.toInstant(), ZoneOffset.UTC))
    private val request = CompanyMergeSendCommand(11L, 22L, 33L, 44L, 5L, CompanyMergeSendKind.REQUEST)
    private val proposal = CompanyMergeSendCommand(55L, 66L, 33L, 77L, 5L, CompanyMergeSendKind.PROPOSAL)
    private val commandId = UUID.fromString("11111111-2222-4333-8444-555555555555")

    @Test
    fun `신청과 제안 철회는 각각 발신자 회사와 선택한 회차를 유지하고 저장 뒤 현재 사건을 반환한다`() {
        for (command in listOf(request, proposal)) {
            val result = mock(CompanyMergeCaseResult::class.java)
            val query = GetCompanyMergeCaseQuery(command.actorAccountId, command.companyId, command.caseId)
            val outcome = CompanyMergePersistenceOutcome.Success(command.caseId, 6L)
            `when`(persistence.change(command, false, now)).thenReturn(outcome)
            `when`(queries.get(query)).thenReturn(result)

            assertThat(service.withdraw(command)).isSameAs(result)

            val calls = inOrder(persistence, queries)
            calls.verify(persistence).change(command, false, now)
            calls.verify(queries).get(query)
        }
        verifyNoMoreInteractions(persistence, queries)
    }

    @Test
    fun `재발송은 식별키와 회차를 유지하고 메시지 경계와 주입 시각을 한 번만 원자적 저장 포트에 전달한다`() {
        val requestMessage = "가".repeat(1000)
        val sourceResend = request.copy(commandId = commandId, message = "  $requestMessage  ")
        val reviewerResend = proposal.copy(commandId = commandId, message = " \t ")
        val cases = listOf(sourceResend to requestMessage, reviewerResend to null)

        for ((command, expectedMessage) in cases) {
            val write = command.copy(message = expectedMessage)
            val query = GetCompanyMergeCaseQuery(command.actorAccountId, command.companyId, command.caseId)
            val result = mock(CompanyMergeCaseResult::class.java)
            val outcome = CompanyMergePersistenceOutcome.Success(command.caseId, 6L)
            `when`(persistence.change(write, true, now)).thenReturn(outcome)
            `when`(queries.get(query)).thenReturn(result)

            assertThat(service.resend(command)).isSameAs(result)

            val calls = inOrder(persistence, queries)
            calls.verify(persistence).change(write, true, now)
            calls.verify(queries).get(query)
        }
        verifyNoMoreInteractions(persistence, queries)
    }

    @Test
    fun `식별자와 revision이 양수가 아니거나 재발송 키가 없으면 저장과 조회를 하지 않는다`() {
        val badIdentifiers =
            listOf(
                request.copy(actorAccountId = 0L),
                request.copy(companyId = -1L),
                request.copy(caseId = 0L),
                request.copy(roundId = -1L),
                request.copy(expectedRevision = 0L),
            )
        for (command in badIdentifiers) {
            assertThatThrownBy { service.withdraw(command) }
                .isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThatThrownBy { service.resend(proposal) }
            .isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verifyNoInteractions(persistence, queries)
    }

    @Test
    fun `재발송 메시지가 최대 길이를 초과하거나 내부 제어 문자를 포함하면 저장을 거절한다`() {
        for (message in listOf("가".repeat(1001), "중간\n줄", "제어\u007f문자")) {
            assertThatThrownBy { service.resend(proposal.copy(commandId = commandId, message = message)) }
                .isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        verifyNoInteractions(persistence, queries)
    }

    @Test
    fun `발신 회사 불일치 권한 상실 오래된 revision과 마감 또는 상태 충돌에는 현재 사건을 다시 조회하지 않는다`() {
        val failures =
            listOf(
                CompanyMergePersistenceOutcome.NotFound to CompanyMergeErrorCode.CASE_NOT_FOUND,
                CompanyMergePersistenceOutcome.Forbidden to CompanyMergeErrorCode.REVIEW_FORBIDDEN,
                CompanyMergePersistenceOutcome.RevisionConflict to CompanyMergeErrorCode.REVISION_CONFLICT,
                CompanyMergePersistenceOutcome.StateConflict to CompanyMergeErrorCode.STATE_CONFLICT,
            )
        for ((index, failure) in failures.withIndex()) {
            val (outcome, errorCode) = failure
            val command = proposal.copy(roundId = proposal.roundId + index, commandId = commandId)
            `when`(persistence.change(command, true, now)).thenReturn(outcome)

            assertThatThrownBy { service.resend(command) }
                .isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(errorCode)

            verify(persistence).change(command, true, now)
        }
        verifyNoInteractions(queries)
        verifyNoMoreInteractions(persistence)
    }

    @Test
    fun `저장 뒤 현재 사건 조회에 실패해도 재발송 저장과 알림을 다시 일으키지 않는다`() {
        val command = request.copy(commandId = commandId)
        val query = GetCompanyMergeCaseQuery(command.actorAccountId, command.companyId, command.caseId)
        val lostAccess = MateException(CompanyMergeErrorCode.REVIEW_FORBIDDEN)
        `when`(persistence.change(command, true, now)).thenReturn(CompanyMergePersistenceOutcome.Success(command.caseId, 6L))
        `when`(queries.get(query)).thenThrow(lostAccess)

        assertThatThrownBy { service.resend(command) }.isSameAs(lostAccess)

        val calls = inOrder(persistence, queries)
        calls.verify(persistence).change(command, true, now)
        calls.verify(queries).get(query)
        verifyNoMoreInteractions(persistence, queries)
    }
}
