package kr.co.mate.mate_api.adapter.input.web.companyregistrationdispute

import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeAppealResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeBusinessIdentityResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCaseDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCleanupResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompaniesResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompanyDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeCompanyResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeContactHistoryResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeContactResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionExecutionResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionHistoryResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeDetailUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeEvidenceType
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListItemResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListQuery
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListScope
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeListUseCase
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeReviewRequestResult
import kr.co.mate.mate_api.application.port.input.companyregistrationdispute.CompanyRegistrationDisputeVerificationEvidenceResult
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeContactType
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeDecision
import kr.co.mate.mate_api.domain.companyregistrationdispute.CompanyRegistrationDisputeReviewReason
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.AdminRequestActor
import kr.co.mate.mate_api.global.security.AdminRequestActorResolver
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyRegistrationDisputeController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class CompanyRegistrationDisputeControllerTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @MockitoBean private lateinit var useCase: CompanyRegistrationDisputeListUseCase

    @MockitoBean private lateinit var detailUseCase: CompanyRegistrationDisputeDetailUseCase

    @MockitoBean private lateinit var decisionUseCase: CompanyRegistrationDisputeDecisionUseCase

    @MockitoBean private lateinit var actorResolver: AdminRequestActorResolver

    @Test
    fun `목록 query 기본값과 심사 사유 필터를 use case로 전달한다`() {
        var captured: CompanyRegistrationDisputeListQuery? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            CompanyRegistrationDisputeListResult(emptyList(), 2, 50, 0)
        }.`when`(useCase).find(anyQuery())

        mockMvc
            .perform(
                get("/api/v1/admin/company-registration-disputes")
                    .param("scope", "COMPLETED")
                    .param("reviewReason", "VERIFIED_COMPANY_RESPONSE_OVERDUE")
                    .param("page", "2")
                    .param("size", "50"),
            ).andExpect(status().isOk)

        assertThat(captured)
            .isEqualTo(
                CompanyRegistrationDisputeListQuery(
                    CompanyRegistrationDisputeListScope.COMPLETED,
                    CompanyRegistrationDisputeReviewReason.VERIFIED_COMPANY_RESPONSE_OVERDUE,
                    2,
                    50,
                ),
            )
    }

    @Test
    fun `목록은 심사 식별 정보만 반환하고 민감한 상세 필드를 노출하지 않는다`() {
        doAnswer {
            CompanyRegistrationDisputeListResult(
                listOf(
                    CompanyRegistrationDisputeListItemResult(
                        caseId = 7,
                        reviewReason = CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                        caseStatus = CompanyMergeCaseStatus.APPEAL_SUBMITTED,
                        businessNumber = "1234567890",
                        verifiedCompany = CompanyRegistrationDisputeCompanyResult(10, "인증 회사"),
                        sourceCompany = CompanyRegistrationDisputeCompanyResult(11, "원본 회사"),
                        revision = 3,
                        actionRequiredAt = OffsetDateTime.parse("2026-08-27T09:00:00+09:00"),
                        latestDecision = null,
                        decidedAt = null,
                    ),
                ),
                0,
                20,
                1,
            )
        }.`when`(useCase).find(anyQuery())

        val response =
            mockMvc
                .perform(get("/api/v1/admin/company-registration-disputes"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.items[0].caseId").value(7))
                .andExpect(jsonPath("$.data.items[0].reviewReason").value("APPEAL_SUBMITTED"))
                .andExpect(jsonPath("$.data.items[0].verifiedCompany.name").value("인증 회사"))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andReturn()
        val item =
            JsonMapper
                .builder()
                .build()
                .readTree(response.response.contentAsString)
                .path("data")
                .path("items")[0]

        listOf("message", "decisionReason", "userResponse", "document", "members", "permissions")
            .forEach { sensitiveField -> assertThat(item.has(sensitiveField)).isFalse() }
    }

    @Test
    fun `상세는 구조화된 검증 근거와 account actor만 반환하고 원문과 개인정보는 노출하지 않는다`() {
        doAnswer { detailResult() }.`when`(detailUseCase).get(7L)

        val response =
            mockMvc
                .perform(get("/api/v1/admin/company-registration-disputes/7"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.case.reviewRequest.requestedByAccountId").value(31))
                .andExpect(jsonPath("$.data.case.appeal.submittedByAccountId").value(32))
                .andExpect(jsonPath("$.data.verificationEvidence.detectedDocumentKind").value("BUSINESS_REGISTRATION_CERTIFICATE"))
                .andExpect(jsonPath("$.data.verificationEvidence.issueDate").value("2026-08-10"))
                .andExpect(jsonPath("$.data.verificationEvidence.businessNumberNormalized").value("1234567890"))
                .andExpect(jsonPath("$.data.verificationEvidence.openingDate").value("2020-01-02"))
                .andExpect(jsonPath("$.data.contacts.items[0].actorAccountId").value(33))
                .andExpect(jsonPath("$.data.decisions.items[0].actorOperatorId").value(34))
                .andReturn()

        assertThat(response.response.contentAsString).doesNotContain(
            "storageKey",
            "bucket",
            "originalFileName",
            "requestDigest",
            "idempotencyKey",
            "confidence",
            "representativeName",
            "membership",
            "permission",
            "rawText",
        )
    }

    @Test
    fun `운영 판정은 AdminRequestActorResolver의 operator ID와 principal을 command에 전달한다`() {
        val idempotencyKey = UUID.randomUUID()
        var captured: CompanyRegistrationDisputeDecisionCommand? = null
        doAnswer { AdminRequestActor("admin:operator-17", 17) }.`when`(actorResolver).resolve(anyAuthentication())
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            CompanyRegistrationDisputeDecisionExecutionResult(
                7,
                CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
                4,
                CompanyMergeCaseStatus.CLEANUP_PENDING,
                OffsetDateTime.parse("2026-08-27T10:00:00+09:00"),
                false,
            )
        }.`when`(decisionUseCase).decide(anyDecisionCommand())

        mockMvc
            .perform(
                post("/api/v1/admin/company-registration-disputes/7/decisions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "expectedRevision": 3,
                          "idempotencyKey": "$idempotencyKey",
                          "decision": "KEEP_VERIFIED_COMPANY",
                          "decisionReason": "인증 회사를 유지합니다.",
                          "userResponse": "이의제기를 검토했습니다."
                        }
                        """.trimIndent(),
                    ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.caseId").value(7))
            .andExpect(jsonPath("$.data.revision").value(4))
            .andExpect(jsonPath("$.data.status").value("CLEANUP_PENDING"))
            .andExpect(jsonPath("$.data.replayed").value(false))

        assertThat(captured).isEqualTo(
            CompanyRegistrationDisputeDecisionCommand(
                7,
                3,
                idempotencyKey,
                CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
                "인증 회사를 유지합니다.",
                "이의제기를 검토했습니다.",
                "admin:operator-17",
                17,
            ),
        )
    }

    @Test
    fun `size 상한을 넘으면 use case 호출 전에 거부한다`() {
        mockMvc
            .perform(get("/api/v1/admin/company-registration-disputes").param("size", "101"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun anyQuery(): CompanyRegistrationDisputeListQuery =
        any(CompanyRegistrationDisputeListQuery::class.java) ?: CompanyRegistrationDisputeListQuery()

    private fun anyDecisionCommand(): CompanyRegistrationDisputeDecisionCommand =
        any(CompanyRegistrationDisputeDecisionCommand::class.java)
            ?: CompanyRegistrationDisputeDecisionCommand(
                1,
                1,
                UUID.randomUUID(),
                CompanyRegistrationDisputeDecision.KEEP_VERIFIED_COMPANY,
                "reason",
                "response",
                "actor",
                null,
            )

    private fun anyAuthentication(): org.springframework.security.core.Authentication =
        any(org.springframework.security.core.Authentication::class.java)
            ?: org.springframework.security.authentication
                .UsernamePasswordAuthenticationToken("fallback", "")

    private fun detailResult(): CompanyRegistrationDisputeDetailResult {
        val createdAt = OffsetDateTime.parse("2026-08-20T09:00:00+09:00")
        return CompanyRegistrationDisputeDetailResult(
            case =
                CompanyRegistrationDisputeCaseDetailResult(
                    caseId = 7,
                    type = CompanyMergeCaseType.CROSS_COMPANY,
                    status = CompanyMergeCaseStatus.APPEAL_SUBMITTED,
                    currentReviewReason = CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                    revision = 3,
                    businessNumber = "1234567890",
                    initiatedByAccountId = 30,
                    createdAt = createdAt,
                    updatedAt = createdAt.plusDays(2),
                    decisionDueAt = createdAt.plusDays(7),
                    reviewRequest = CompanyRegistrationDisputeReviewRequestResult(31, createdAt, "확인 요청"),
                    rejection = null,
                    appeal = CompanyRegistrationDisputeAppealResult(32, createdAt.plusDays(2)),
                    finalization = null,
                    cleanupStartedAt = null,
                    cleanupCompletedAt = null,
                ),
            companies =
                CompanyRegistrationDisputeCompaniesResult(
                    verified = CompanyRegistrationDisputeCompanyDetailResult(10, "인증 회사", "VERIFIED", null),
                    source = CompanyRegistrationDisputeCompanyDetailResult(11, "원본 회사", "UNVERIFIED", null),
                ),
            businessIdentity =
                CompanyRegistrationDisputeBusinessIdentityResult(
                    "VERIFIED",
                    10,
                    11,
                    createdAt.minusDays(1),
                    null,
                ),
            verificationEvidence =
                CompanyRegistrationDisputeVerificationEvidenceResult(
                    evidenceType = CompanyRegistrationDisputeEvidenceType.DOCUMENT,
                    documentType = "BUSINESS_REGISTRATION",
                    versionStatus = "VERIFIED",
                    detectedDocumentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    issueDate = LocalDate.parse("2026-08-10"),
                    businessNumberNormalized = "1234567890",
                    openingDate = LocalDate.parse("2020-01-02"),
                    outcome = "VERIFIED",
                    rejectionReason = null,
                    ntsAuthenticityStatus = "VALID",
                    ntsAuthenticityCheckedAt = createdAt.minusDays(1),
                    ntsBusinessStatus = "ACTIVE",
                    ntsBusinessStatusCheckedAt = createdAt.minusDays(1),
                    naraLookupStatus = "MATCHED",
                    naraCheckedAt = createdAt.minusDays(1),
                    verifiedAt = createdAt.minusDays(1),
                ),
            contacts =
                CompanyRegistrationDisputeContactHistoryResult(
                    listOf(CompanyRegistrationDisputeContactResult(1, CompanyMergeContactType.INQUIRY, 33, "문의", createdAt)),
                    false,
                ),
            cleanup = CompanyRegistrationDisputeCleanupResult("PENDING", 1, createdAt.plusDays(1), null, null),
            decisions =
                CompanyRegistrationDisputeDecisionHistoryResult(
                    listOf(
                        CompanyRegistrationDisputeDecisionResult(
                            1,
                            CompanyRegistrationDisputeReviewReason.APPEAL_SUBMITTED,
                            CompanyRegistrationDisputeDecision.REQUIRE_COMPANY_REVIEW,
                            2,
                            3,
                            "admin:34",
                            34,
                            "추가 검토",
                            "회사에 추가 확인을 요청했습니다.",
                            createdAt.plusDays(3),
                        ),
                    ),
                    false,
                ),
        )
    }
}
