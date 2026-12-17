package kr.co.mate.mate_api.adapter.input.web.companymembership.membershiprequest

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CancelCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipApplicationContextUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCommandUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestCompanyResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestDecisionUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewCapabilities
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewDetailUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageQuery
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewPageResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CompanyMembershipRequestReviewResult
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.CreateCompanyMembershipRequestCommand
import kr.co.mate.mate_api.application.port.input.companymembership.membershiprequest.MyCompanyMembershipRequestQueryUseCase
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipRequestStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyMembershipRequestController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class, AuthenticationCorsConfiguration::class, UserApiSecurityConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=operations-token",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class CompanyMembershipRequestControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var contextUseCase: CompanyMembershipApplicationContextUseCase

    @MockitoBean
    private lateinit var commandUseCase: CompanyMembershipRequestCommandUseCase

    @MockitoBean
    private lateinit var myQueryUseCase: MyCompanyMembershipRequestQueryUseCase

    @MockitoBean
    private lateinit var reviewQueryUseCase: CompanyMembershipRequestReviewQueryUseCase

    @MockitoBean
    private lateinit var reviewDetailUseCase: CompanyMembershipRequestReviewDetailUseCase

    @MockitoBean
    private lateinit var decisionUseCase: CompanyMembershipRequestDecisionUseCase

    @Test
    fun `create and cancel bind principal and return no-store request state`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer { requestResult() }.`when`(commandUseCase).create(anyCreate())
        doAnswer { requestResult(CompanyMembershipRequestStatus.CANCELED, 2L) }.`when`(commandUseCase).cancel(anyCancel())

        mockMvc
            .perform(
                post("/api/v1/company-membership-requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"companyId":2,"representative":false,"positionId":3,"message":"안녕하세요"}"""),
            ).andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andExpect(jsonPath("$.data.company.maskedRepresentativeName").value("김*찬"))
            .andExpect(jsonPath("$.data.company.primaryIndustryName").value("지반조성ㆍ포장공사업"))
            .andExpect(jsonPath("$.data.company.representativeName").doesNotHaveJsonPath())
        mockMvc
            .perform(
                delete("/api/v1/company-membership-requests/4")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .queryParam("expectedVersion", "1"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELED"))
            .andExpect(jsonPath("$.data.company.maskedRepresentativeName").value("김*찬"))
            .andExpect(jsonPath("$.data.company.primaryIndustryName").value("지반조성ㆍ포장공사업"))
            .andExpect(jsonPath("$.data.version").value(2))
    }

    @Test
    fun `review page exposes actor capabilities without making web infer role`() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
        doAnswer {
            CompanyMembershipRequestReviewPageResult(
                listOf(reviewResult()),
                CompanyMembershipRequestReviewCapabilities(true, false, false, false),
                0,
                20,
                1L,
            )
        }.`when`(reviewQueryUseCase).findPage(anyReviewPageQuery())

        mockMvc
            .perform(
                get("/api/v1/companies/2/membership-requests")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.capabilities.canReview").value(true))
            .andExpect(jsonPath("$.data.content[0].capabilities.canApproveRepresentative").value(false))
    }

    private fun requestResult(
        status: CompanyMembershipRequestStatus = CompanyMembershipRequestStatus.PENDING,
        version: Long = 1L,
    ) = CompanyMembershipRequestResult(
        4L,
        CompanyMembershipRequestCompanyResult(
            2L,
            "메이트",
            "1234567890",
            "서울",
            CompanyVerificationStatus.VERIFIED,
            "김*찬",
            "지반조성ㆍ포장공사업",
        ),
        false,
        3L,
        "사원",
        null,
        "안녕하세요",
        status,
        version,
        null,
        null,
        null,
        null,
        null,
        null,
        emptySet(),
        NOW,
        NOW,
        NOW.takeIf { status == CompanyMembershipRequestStatus.CANCELED },
    )

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCreate(): CreateCompanyMembershipRequestCommand {
        any<CreateCompanyMembershipRequestCommand>()
        return CreateCompanyMembershipRequestCommand(1L, 2L, false, 3L, null, null)
    }

    private fun anyCancel(): CancelCompanyMembershipRequestCommand {
        any<CancelCompanyMembershipRequestCommand>()
        return CancelCompanyMembershipRequestCommand(1L, 4L, 1L)
    }

    private fun anyReviewPageQuery(): CompanyMembershipRequestReviewPageQuery {
        any<CompanyMembershipRequestReviewPageQuery>()
        return CompanyMembershipRequestReviewPageQuery(1L, 2L, 0, 20)
    }

    private fun reviewResult() =
        CompanyMembershipRequestReviewResult(
            requestId = 4L,
            accountId = 5L,
            accountName = "신청자",
            googleVerifiedEmail =
                kr.co.mate.mate_api.domain.common.vo.Email
                    .of("google@example.com"),
            companyId = 2L,
            requestedRepresentative = false,
            requestedPositionId = 3L,
            requestedPositionName = "사원",
            proposedPositionName = null,
            message = null,
            status = CompanyMembershipRequestStatus.PENDING,
            version = 1L,
            rejectionReason = null,
            appliedRepresentative = null,
            appliedPositionId = null,
            appliedPositionName = null,
            appliedMembershipId = null,
            appliedRole = null,
            appliedPermissions = emptySet<CompanyPermission>(),
            capabilities = CompanyMembershipRequestReviewCapabilities(true, false, false, false),
            createdAt = NOW,
            updatedAt = NOW,
            completedAt = null,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-26T00:00:00Z")
        val PRINCIPAL = AccountPrincipal(1L, UUID.fromString("00000000-0000-0000-0000-000000000150"))
    }
}
