package kr.co.mate.mate_api.adapter.input.web.companymerge

import kr.co.mate.mate_api.adapter.input.web.companymerge.request.CompanyMergeMemberDraftRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.CompanyMergeRevisionRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeManualSettingsRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeMemberRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeMembersRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.RejectCompanyMergeRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.RequestCompanyMergeRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.SubmitCompanyMergeContactRequest
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeActionAvailabilityResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeContactUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDecisionResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberReviewDecision
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberSelector
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeManualSettingsCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMembersCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RejectCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.SubmitCompanyMergeContactCommand
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

class CompanyMergeControllerTest {
    private val getUseCase = mock(GetCompanyMergeCaseUseCase::class.java)
    private val findCurrentUseCase = mock(FindCurrentCompanyMergeCaseUseCase::class.java)
    private val requestUseCase = mock(RequestCompanyMergeUseCase::class.java)
    private val reviewUseCase = mock(ReviewCompanyMergeUseCase::class.java)
    private val contactUseCase = mock(CompanyMergeContactUseCase::class.java)
    private val proposeUseCase = mock(kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeUseCase::class.java)
    private val respondUseCase =
        mock(kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalUseCase::class.java)
    private val controller =
        CompanyMergeController(
            getUseCase,
            findCurrentUseCase,
            requestUseCase,
            reviewUseCase,
            contactUseCase,
            proposeUseCase,
            respondUseCase,
        )

    @Test
    fun `제안과 응답은 인증 actor 경로 revision 사유를 전달하고 200 no-store 계약을 유지한다`() {
        val proposal =
            kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeCommand(
                PRINCIPAL.accountId,
                20L,
                30L,
                1L,
                "제안",
            )
        val response =
            kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalCommand(
                PRINCIPAL.accountId,
                20L,
                30L,
                2L,
                kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision.DECLINE,
                "사유",
            )
        `when`(proposeUseCase.propose(proposal)).thenReturn(RESULT)
        `when`(respondUseCase.respond(response)).thenReturn(RESULT)
        assertOk(
            controller.propose(
                PRINCIPAL,
                20L,
                30L,
                kr.co.mate.mate_api.adapter.input.web.companymerge.request
                    .ProposeCompanyMergeRequest(1L, "제안"),
            ),
        )
        assertOk(
            controller.respondToProposal(
                PRINCIPAL,
                20L,
                30L,
                kr.co.mate.mate_api.adapter.input.web.companymerge.request
                    .RespondToCompanyMergeProposalRequest(2L, response.decision, "사유"),
            ),
        )
        verify(proposeUseCase).propose(proposal)
        verify(respondUseCase).respond(response)
    }

    @Test
    fun `접근 가능한 현재 case가 없으면 정상 empty 응답을 반환한다`() {
        val response = controller.current(PRINCIPAL, 20L)

        assertThat(response.statusCode).isEqualTo(HttpStatus.NO_CONTENT)
        assertThat(response.headers.cacheControl).contains("no-store")
        verify(findCurrentUseCase).find(FindCurrentCompanyMergeCaseQuery(PRINCIPAL.accountId, 20L))
    }

    @Test
    fun `조회와 source 요청은 인증 주체와 revision 메시지를 application command로 전달한다`() {
        val currentQuery = FindCurrentCompanyMergeCaseQuery(PRINCIPAL.accountId, 20L)
        val getQuery = GetCompanyMergeCaseQuery(PRINCIPAL.accountId, 20L, 30L)
        val requestCommand = RequestCompanyMergeCommand(PRINCIPAL.accountId, 20L, 30L, 1L, "검토 요청")
        `when`(findCurrentUseCase.find(currentQuery)).thenReturn(RESULT)
        `when`(getUseCase.get(getQuery)).thenReturn(RESULT)
        `when`(requestUseCase.request(requestCommand)).thenReturn(RESULT)

        assertOk(controller.current(PRINCIPAL, 20L))
        assertOk(controller.get(PRINCIPAL, 20L, 30L))
        assertOk(controller.request(PRINCIPAL, 20L, 30L, RequestCompanyMergeRequest(1L, "검토 요청")))
        verify(findCurrentUseCase).find(currentQuery)
        verify(getUseCase).get(getQuery)
        verify(requestUseCase).request(requestCommand)
    }

    @Test
    @DisplayName("팀원 목록의 연락 이메일과 검토 상세의 Google 확인 이메일을 구분해 응답한다")
    fun get_reviewMember_returnsSeparateEmails() {
        val member =
            CompanyMergeMemberDecisionResult(
                sourceMembershipId = 40L,
                sourceAccountId = 2L,
                displayName = "팀원",
                sourcePositionId = 5L,
                sourcePositionType = CompanyPositionType.CUSTOM,
                sourcePositionName = "사원",
                sourcePermissions = emptySet(),
                decision = CompanyMergeMemberDecisionStatus.PENDING,
                targetRepresentative = false,
                targetPositionId = null,
                targetPositionName = "사원",
                permissionPreset = CompanyPermissionPreset.VIEWER,
                extraPermissions = emptySet(),
                email = "contact@example.com",
                googleVerifiedEmail = "verified@example.com",
            )
        val query = GetCompanyMergeCaseQuery(PRINCIPAL.accountId, 10L, 30L)
        `when`(getUseCase.get(query)).thenReturn(RESULT.copy(actions = RESULT.actions.copy(canReview = true), members = listOf(member)))

        val mapper = JsonMapper.builder().build()
        val response = controller.get(PRINCIPAL, 10L, 30L)
        val json =
            mapper
                .readTree(mapper.writeValueAsString(response.body))
                .path("data")
                .path("members")
                .path(0)
        assertThat(response.headers.cacheControl).contains("no-store")
        assertThat(json.path("email").asString()).isEqualTo("contact@example.com")
        assertThat(json.path("googleVerifiedEmail").asString()).isEqualTo("verified@example.com")
    }

    @Test
    fun `조회 응답 JSON은 검토자 거절 사유를 rejectionReason으로 내려준다`() {
        val getQuery = GetCompanyMergeCaseQuery(PRINCIPAL.accountId, 20L, 30L)
        `when`(getUseCase.get(getQuery)).thenReturn(
            RESULT.copy(
                status = CompanyMergeCaseStatus.REJECTED,
                rejectionOrigin = CompanyMergeRejectionOrigin.TARGET_REVIEW_REJECTED,
                rejectionReason = "제출 자료가 부족합니다",
            ),
        )

        val mapper = JsonMapper.builder().build()
        val json = mapper.readTree(mapper.writeValueAsString(controller.get(PRINCIPAL, 20L, 30L).body)).path("data")

        assertThat(json.path("rejectionOrigin").asString()).isEqualTo("TARGET_REVIEW_REJECTED")
        assertThat(json.path("rejectionReason").asString()).isEqualTo("제출 자료가 부족합니다")
    }

    @Test
    fun `검토 endpoint는 구성원 선택 직급 권한과 종료 결정을 손실 없이 command로 변환한다`() {
        val draftRequest =
            CompanyMergeMemberDraftRequest(
                representative = false,
                targetPositionId = null,
                targetPositionName = "현장팀장",
                permissionPreset = CompanyPermissionPreset.AGENT,
                extraPermissionCodes = listOf("COMPANY_MEMBER_LIST_VIEW"),
            )
        val draft = CompanyMergeMemberDraftCommand(false, null, "현장팀장", CompanyPermissionPreset.AGENT, listOf("COMPANY_MEMBER_LIST_VIEW"))
        val memberCommand =
            DecideCompanyMergeMemberCommand(PRINCIPAL.accountId, 10L, 30L, 40L, 1L, CompanyMergeMemberReviewDecision.APPROVE, draft)
        val positionCommand =
            DecideCompanyMergeMembersCommand(
                PRINCIPAL.accountId,
                10L,
                30L,
                1L,
                CompanyMergeMemberSelector.SourcePosition(50L),
                CompanyMergeMemberReviewDecision.APPROVE,
                draft,
            )
        val membershipsCommand =
            DecideCompanyMergeMembersCommand(
                PRINCIPAL.accountId,
                10L,
                30L,
                1L,
                CompanyMergeMemberSelector.Memberships(setOf(40L, 41L)),
                CompanyMergeMemberReviewDecision.REJECT,
                null,
            )
        val manualCommand =
            DecideCompanyMergeManualSettingsCommand(PRINCIPAL.accountId, 10L, 30L, 1L, CompanyMergeManualSettingsDecision.TRANSFER)
        val approvalCommand = ApproveCompanyMergeRepresentativesCommand(PRINCIPAL.accountId, 10L, 30L, 1L)
        val rejectionCommand = RejectCompanyMergeCommand(PRINCIPAL.accountId, 10L, 30L, 1L, "정보 불일치")
        val finalizeCommand = FinalizeCompanyMergeCommand(PRINCIPAL.accountId, 10L, 30L, 1L)
        `when`(reviewUseCase.decideMember(memberCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.decideMembers(positionCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.decideMembers(membershipsCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.decideManualSettings(manualCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.approveRepresentatives(approvalCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.reject(rejectionCommand)).thenReturn(RESULT)
        `when`(reviewUseCase.finalize(finalizeCommand)).thenReturn(RESULT)

        assertOk(
            controller.decideMember(
                PRINCIPAL,
                10L,
                30L,
                40L,
                DecideCompanyMergeMemberRequest(1L, CompanyMergeMemberReviewDecision.APPROVE, draftRequest),
            ),
        )
        assertOk(
            controller.decideMembers(
                PRINCIPAL,
                10L,
                30L,
                DecideCompanyMergeMembersRequest(1L, 50L, emptySet(), CompanyMergeMemberReviewDecision.APPROVE, draftRequest),
            ),
        )
        assertOk(
            controller.decideMembers(
                PRINCIPAL,
                10L,
                30L,
                DecideCompanyMergeMembersRequest(1L, null, setOf(40L, 41L), CompanyMergeMemberReviewDecision.REJECT, null),
            ),
        )
        assertOk(
            controller.decideManualSettings(
                PRINCIPAL,
                10L,
                30L,
                DecideCompanyMergeManualSettingsRequest(1L, CompanyMergeManualSettingsDecision.TRANSFER),
            ),
        )
        assertOk(controller.approveRepresentatives(PRINCIPAL, 10L, 30L, CompanyMergeRevisionRequest(1L)))
        assertOk(controller.reject(PRINCIPAL, 10L, 30L, RejectCompanyMergeRequest(1L, "정보 불일치")))
        assertOk(controller.finalize(PRINCIPAL, 10L, 30L, CompanyMergeRevisionRequest(1L)))
        verify(reviewUseCase).decideMember(memberCommand)
        verify(reviewUseCase).decideMembers(positionCommand)
        verify(reviewUseCase).decideMembers(membershipsCommand)
        verify(reviewUseCase).decideManualSettings(manualCommand)
        verify(reviewUseCase).approveRepresentatives(approvalCommand)
        verify(reviewUseCase).reject(rejectionCommand)
        verify(reviewUseCase).finalize(finalizeCommand)
    }

    @Test
    fun `이의제기와 문의는 요청 종류만 나누고 같은 idempotency 계약을 전달한다`() {
        val key = UUID.fromString("00000000-0000-0000-0000-000000000145")
        val command = SubmitCompanyMergeContactCommand(PRINCIPAL.accountId, 20L, 30L, 1L, key, "문의 내용")
        `when`(contactUseCase.appeal(command)).thenReturn(RESULT)
        `when`(contactUseCase.inquire(command)).thenReturn(RESULT)
        val request = SubmitCompanyMergeContactRequest(1L, key, "문의 내용")

        assertOk(controller.appeal(PRINCIPAL, 20L, 30L, request))
        assertOk(controller.inquire(PRINCIPAL, 20L, 30L, request))
        verify(contactUseCase).appeal(command)
        verify(contactUseCase).inquire(command)
    }

    @Test
    fun `bulk 검토는 직급과 구성원 선택을 동시에 보내거나 모두 비우면 거절한다`() {
        listOf(
            DecideCompanyMergeMembersRequest(1L, 50L, setOf(40L), CompanyMergeMemberReviewDecision.APPROVE, null),
            DecideCompanyMergeMembersRequest(1L, null, emptySet(), CompanyMergeMemberReviewDecision.APPROVE, null),
        ).forEach { request ->
            assertThatThrownBy { controller.decideMembers(PRINCIPAL, 10L, 30L, request) }
                .isInstanceOfSatisfying(MateException::class.java) { exception ->
                    assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
                }
        }
    }

    private fun assertOk(response: ResponseEntity<*>) {
        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.headers.cacheControl).contains("no-store")
    }

    private companion object {
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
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
                revision = 1L,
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
