package kr.co.mate.mate_api.application.service.companymerge

import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.ProposeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyMergeProposalServiceTest {
    private val persistence = mock(CompanyMergeProposalPersistencePort::class.java)
    private val queries = mock(GetCompanyMergeCaseUseCase::class.java)
    private val now = OffsetDateTime.parse("2026-09-01T12:00:00Z")
    private val service = CompanyMergeProposalService(persistence, queries, Clock.fixed(now.toInstant(), ZoneOffset.UTC))

    @Test
    fun `제안 메시지와 서버 시각을 저장하고 권한이 적용된 조회 결과만 반환한다`() {
        val result = mock(CompanyMergeCaseResult::class.java)
        val write = ProposeCompanyMergePersistenceCommand(1L, 2L, 3L, 1L, "제안", now)
        `when`(persistence.propose(write)).thenReturn(CompanyMergePersistenceOutcome.Success(3L, 2L))
        `when`(queries.get(GetCompanyMergeCaseQuery(1L, 2L, 3L))).thenReturn(result)
        assertThat(service.propose(ProposeCompanyMergeCommand(1L, 2L, 3L, 1L, "  제안  "))).isSameAs(result)
        verify(persistence).propose(write)
    }

    @Test
    fun `유효한 수락과 최대 길이 거절은 서버 시각으로 저장하고 source 조회 결과를 반환한다`() {
        val result = mock(CompanyMergeCaseResult::class.java)
        val query = GetCompanyMergeCaseQuery(11L, 22L, 33L)
        `when`(queries.get(query)).thenReturn(result)
        val responses =
            listOf(
                CompanyMergeProposalResponseDecision.ACCEPT to null,
                CompanyMergeProposalResponseDecision.DECLINE to "  ${"가".repeat(500)}  ",
            )
        for ((decision, reason) in responses) {
            val write = RespondToCompanyMergeProposalPersistenceCommand(11L, 22L, 33L, 4L, decision, reason?.trim(), now)
            `when`(persistence.respond(write)).thenReturn(CompanyMergePersistenceOutcome.Success(33L, 5L))
            assertThat(service.respond(RespondToCompanyMergeProposalCommand(11L, 22L, 33L, 4L, decision, reason)))
                .isSameAs(result)
            verify(persistence).respond(write)
        }
        verify(queries, org.mockito.Mockito.times(2)).get(query)
    }

    @Test
    fun `응답 저장의 결정과 대표자 승인 오류는 공개 오류로 변환하고 조회하지 않는다`() {
        val write =
            RespondToCompanyMergeProposalPersistenceCommand(1L, 2L, 3L, 1L, CompanyMergeProposalResponseDecision.ACCEPT, null, now)
        for ((outcome, code) in listOf(
            CompanyMergePersistenceOutcome.InvalidDecision to CompanyMergeErrorCode.INVALID_REVIEW_DECISION,
            CompanyMergePersistenceOutcome.RepresentativeApprovalRequired to CompanyMergeErrorCode.REPRESENTATIVE_APPROVAL_REQUIRED,
        )) {
            `when`(persistence.respond(write)).thenReturn(outcome)
            assertThatThrownBy {
                service.respond(RespondToCompanyMergeProposalCommand(1L, 2L, 3L, 1L, CompanyMergeProposalResponseDecision.ACCEPT, null))
            }.isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(code)
        }
        verifyNoInteractions(queries)
    }

    @Test
    fun `거절에는 공백 아닌 사유가 필요하며 수락에는 사유를 저장하지 않는다`() {
        for (reason in listOf(null, "", " ")) {
            assertThatThrownBy {
                service.respond(RespondToCompanyMergeProposalCommand(1L, 2L, 3L, 1L, CompanyMergeProposalResponseDecision.DECLINE, reason))
            }.isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThatThrownBy {
            service.respond(RespondToCompanyMergeProposalCommand(1L, 2L, 3L, 1L, CompanyMergeProposalResponseDecision.ACCEPT, "거절 사유"))
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verifyNoInteractions(persistence, queries)
    }

    @Test
    fun `길이 초과 제어 문자와 잘못된 revision은 저장 전에 실패한다`() {
        for (message in listOf("a".repeat(1001), "중간\n줄")) {
            assertThatThrownBy { service.propose(ProposeCompanyMergeCommand(1L, 2L, 3L, 1L, message)) }
                .isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThatThrownBy { service.propose(ProposeCompanyMergeCommand(1L, 2L, 3L, 0L, null)) }
            .isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        assertThatThrownBy {
            service.respond(
                RespondToCompanyMergeProposalCommand(1L, 2L, 3L, 1L, CompanyMergeProposalResponseDecision.DECLINE, "a".repeat(501)),
            )
        }.isInstanceOf(MateException::class.java)
            .extracting("errorCode")
            .isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        verifyNoInteractions(persistence, queries)
    }

    @Test
    fun `저장 접근 및 상태 충돌은 기존 API 오류를 반환하고 후속 조회하지 않는다`() {
        val write = ProposeCompanyMergePersistenceCommand(1L, 2L, 3L, 1L, null, now)
        val errors =
            listOf(
                CompanyMergePersistenceOutcome.NotFound to CompanyMergeErrorCode.CASE_NOT_FOUND,
                CompanyMergePersistenceOutcome.Forbidden to CompanyMergeErrorCode.REVIEW_FORBIDDEN,
                CompanyMergePersistenceOutcome.RevisionConflict to CompanyMergeErrorCode.REVISION_CONFLICT,
                CompanyMergePersistenceOutcome.StateConflict to CompanyMergeErrorCode.STATE_CONFLICT,
            )
        for ((outcome, code) in errors) {
            `when`(persistence.propose(write)).thenReturn(outcome)
            assertThatThrownBy { service.propose(ProposeCompanyMergeCommand(1L, 2L, 3L, 1L, null)) }
                .isInstanceOf(MateException::class.java)
                .extracting("errorCode")
                .isEqualTo(code)
        }
        verifyNoInteractions(queries)
    }
}
