package kr.co.mate.mate_api.adapter.input.web.companymerge

import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeActionAvailabilityResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeSendUseCase
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendKind
import kr.co.mate.mate_api.global.exception.CompanyMergeErrorCode
import kr.co.mate.mate_api.global.exception.GlobalExceptionHandler
import kr.co.mate.mate_api.global.exception.MateException
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.support.StaticMessageSource
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.time.OffsetDateTime
import java.util.UUID

class CompanyMergeSendControllerTest {
    private val useCase = mock(CompanyMergeSendUseCase::class.java)
    private val mvc =
        MockMvcBuilders
            .standaloneSetup(CompanyMergeSendController(useCase))
            .setControllerAdvice(GlobalExceptionHandler(StaticMessageSource()))
            .setCustomArgumentResolvers(AuthenticationPrincipalArgumentResolver())
            .build()

    @BeforeEach
    fun authenticate() {
        SecurityContextHolder.getContext().authentication =
            UsernamePasswordAuthenticationToken(PRINCIPAL, null, emptyList())
    }

    @AfterEach
    fun clearAuthentication() {
        SecurityContextHolder.clearContext()
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `철회는 경로의 발송 종류와 인증 주체 및 revision을 전달한다`(kind: CompanyMergeSendKind) {
        val command = CompanyMergeSendCommand(PRINCIPAL.accountId, 20L, 30L, 45L, 3L, kind)
        `when`(useCase.withdraw(command)).thenReturn(RESULT)

        perform(kind, "withdrawals", """{"expectedRevision":3}""")
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.caseId").value(30))
        verify(useCase).withdraw(command)
    }

    @ParameterizedTest
    @EnumSource(CompanyMergeSendKind::class)
    fun `재발송은 UUID와 메시지를 요구된 종류의 명령으로 전달한다`(kind: CompanyMergeSendKind) {
        val command = CompanyMergeSendCommand(PRINCIPAL.accountId, 20L, 30L, 45L, 3L, kind, COMMAND_ID, "재발송")
        `when`(useCase.resend(command)).thenReturn(RESULT)

        perform(kind, "resends", """{"expectedRevision":3,"commandId":"$COMMAND_ID","message":"재발송"}""")
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.revision").value(4))
        verify(useCase).resend(command)
    }

    @Test
    fun `유효하지 않은 입력은 유스케이스를 호출하지 않는다`() {
        val kind = CompanyMergeSendKind.REQUEST
        perform(kind, "withdrawals", """{"expectedRevision":0}""").andExpect(status().isBadRequest)
        perform(kind, "resends", """{"expectedRevision":3,"commandId":"not-uuid"}""").andExpect(status().isBadRequest)
        val oversized = "a".repeat(1001)
        perform(kind, "resends", """{"expectedRevision":3,"commandId":"$COMMAND_ID","message":"$oversized"}""")
            .andExpect(status().isBadRequest)
        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @CsvSource("REVIEW_FORBIDDEN,403", "CASE_NOT_FOUND,404", "REVISION_CONFLICT,409", "STATE_CONFLICT,409")
    fun `유스케이스의 권한과 충돌 결과는 공통 오류 응답을 유지한다`(
        error: CompanyMergeErrorCode,
        httpStatus: Int,
    ) {
        val kind = CompanyMergeSendKind.PROPOSAL
        val command = CompanyMergeSendCommand(PRINCIPAL.accountId, 20L, 30L, 45L, 3L, kind)
        `when`(useCase.withdraw(command)).thenThrow(MateException(error))

        perform(kind, "withdrawals", """{"expectedRevision":3}""")
            .andExpect(status().`is`(httpStatus))
            .andExpect(jsonPath("$.code").value(error.code))
    }

    private fun perform(
        kind: CompanyMergeSendKind,
        operation: String,
        body: String,
    ): ResultActions {
        val resource = if (kind == CompanyMergeSendKind.REQUEST) "request-rounds" else "proposal-rounds"
        return mvc.perform(
            post("/api/v1/companies/20/merge-cases/30/$resource/45/$operation")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body),
        )
    }

    private companion object {
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
        val COMMAND_ID = UUID.fromString("00000000-0000-0000-0000-000000000151")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val RESULT =
            CompanyMergeCaseResult(
                caseId = 30L,
                type = CompanyMergeCaseType.CROSS_COMPANY,
                status = CompanyMergeCaseStatus.REVIEW_PENDING,
                verifiedCompanyId = 10L,
                verifiedCompanyName = "인증 회사",
                sourceCompanyId = 20L,
                sourceCompanyName = "검토 회사",
                revision = 4L,
                reviewRequested = true,
                requestMessage = "검토 요청",
                manualSettingsDecision = CompanyMergeManualSettingsDecision.SKIP,
                decisionDueAt = NOW.plusDays(1),
                rejectedAt = null,
                appealDueAt = null,
                appealSubmittedAt = null,
                finalizedAt = null,
                finalizedMemberCount = null,
                cleanupStartedAt = null,
                cleanupCompletedAt = null,
                actions = CompanyMergeActionAvailabilityResult(null, null, null, null, null, null, null, null, null, null, null, null),
                members = emptyList(),
                manualSettings = null,
            )
    }
}
