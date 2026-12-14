package kr.co.mate.mate_api.adapter.input.web.companyregistration

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationBusinessNumberCorrectionResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationConflictResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalPrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationProposalResult
import kr.co.mate.mate_api.application.port.input.companyregistration.CompanyRegistrationPublicInformationComparisonResult
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalQuery
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCompanyRegistrationProposalUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCapabilityResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyCertificationResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileResult
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupCompanyProfileSource
import kr.co.mate.mate_api.application.port.input.companyregistration.SignupRegisteredIndustryResult
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationBusinessNumberCorrectionChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationConflictChoice
import kr.co.mate.mate_api.domain.companyregistration.CompanyRegistrationReuseMode
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.CompanyRegistrationProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(CompanyRegistrationProposalController::class)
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
class CompanyRegistrationProposalControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var getUseCase: GetCompanyRegistrationProposalUseCase

    @Test
    fun `JWT가 없으면 제안 use case 전에 공통 401을 반환한다`() {
        mockMvc
            .perform(get(PATH))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value(AuthenticationErrorCode.ACCESS_TOKEN_INVALID.code))

        verifyNoInteractions(getUseCase)
    }

    @Test
    fun `owner는 UUID와 가입 화면에 필요한 단순 제안값만 조회한다`() {
        givenAuthentication()
        var received: GetCompanyRegistrationProposalQuery? = null
        doAnswer { invocation ->
            received = invocation.getArgument(0)
            RESULT
        }.`when`(getUseCase).get(anyQuery())

        val response =
            mockMvc
                .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.proposalId").value(PROPOSAL_ID.toString()))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andExpect(jsonPath("$.data.documentId").value(DOCUMENT_ID.toString()))
                .andExpect(jsonPath("$.data.versionId").value(VERSION_ID.toString()))
                .andExpect(jsonPath("$.data.businessNumber").value("1234567891"))
                .andExpect(jsonPath("$.data.representativeName").value("테스트대표"))
                .andExpect(jsonPath("$.data.openingDate").value("20200101"))
                .andExpect(jsonPath("$.data.primaryIndustry.code").value("4991"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries.length()").value(2))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].industryId").value(7))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].code").value("4991"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[0].name").value("금속창호공사업"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].industryId").value(8))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].code").value("1440"))
                .andExpect(jsonPath("$.data.companyProfile.registeredIndustries[1].name").value("토공사업"))
                .andExpect(jsonPath("$.data.primaryIndustrySelectionRequired").value(false))
                .andExpect(jsonPath("$.data.performanceLookupFailed").value(false))
                .andExpect(jsonPath("$.data.companyProfile.companyInformationSource").value("BUSINESS_REGISTRATION_CERTIFICATE"))
                .andExpect(jsonPath("$.data.companyProfile.telephoneNumberSource").value("NARA_COMPANY"))
                .andExpect(jsonPath("$.data.publicInformationComparison.source").value("NARA_COMPANY"))
                .andExpect(jsonPath("$.data.publicInformationComparison.companyNameDiffers").value(false))
                .andExpect(jsonPath("$.data.publicInformationComparison.businessAddressDiffers").value(true))
                .andExpect(jsonPath("$.data.businessNumberCorrection.currentCompanyId").value(77L))
                .andExpect(jsonPath("$.data.businessNumberCorrection.currentCompanyName").value("현재 미인증 회사"))
                .andExpect(jsonPath("$.data.businessNumberCorrection.currentBusinessNumber").value("0987654321"))
                .andExpect(jsonPath("$.data.businessNumberCorrection.certificateBusinessNumber").value("1234567891"))
                .andExpect(jsonPath("$.data.businessNumberCorrection.decisionRequired").value(true))
                .andExpect(
                    jsonPath("$.data.businessNumberCorrection.allowedChoices[0]")
                        .value("CORRECT_CURRENT_UNVERIFIED"),
                ).andExpect(jsonPath("$.data.status").doesNotExist())
                .andExpect(jsonPath("$.data.source").doesNotExist())
                .andExpect(jsonPath("$.data.editable").doesNotExist())
                .andExpect(jsonPath("$.data.selectionMode").doesNotExist())
                .andExpect(jsonPath("$.data.candidates").doesNotExist())
                .andReturn()

        assertThat(received).isEqualTo(GetCompanyRegistrationProposalQuery(42L, PROPOSAL_ID))
        assertThat(response.response.contentAsString)
            .doesNotContain("resultDigest", "ntsAuthenticity", "naraLookupStatus")
        // 보유 업종 두 건 외에는 기존 제안의 내부 업종 식별자를 노출하지 않는다.
        assertThat(Regex("\"industryId\"").findAll(response.response.contentAsString).count()).isEqualTo(2)
    }

    @Test
    fun `현재 회사 서류 인증에서 업종 선택 가능 여부와 보유 업종을 함께 전달한다`() {
        givenAuthentication()
        val conflict =
            CompanyRegistrationConflictResult(
                existingCompanyId = 51L,
                existingCompanyName = "(주)테스트건설",
                decisionRequired = true,
                allowedChoices = setOf(CompanyRegistrationConflictChoice.REUSE_EXISTING),
                reuseMode = CompanyRegistrationReuseMode.VERIFY_CURRENT_COMPANY,
                currentCompanyIndustrySelectionAllowed = true,
            )
        doAnswer { proposalResult(null, performanceLookupFailed = false, conflict = conflict) }.`when`(getUseCase).get(anyQuery())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.conflict.currentCompanyIndustrySelectionAllowed").value(true))
            .andExpect(jsonPath("$.data.performanceLookupFailed").value(false))
            .andExpect(jsonPath("$.data.conflict.reuseMode").value("VERIFY_CURRENT_COMPANY"))
            .andExpect(jsonPath("$.data.companyProfile.registeredIndustries.length()").value(2))
    }

    @Test
    fun `번호 정정 확인이 필요 없으면 기존 제안 응답에 새 객체를 추가하지 않는다`() {
        givenAuthentication()
        doAnswer { RESULT_WITHOUT_CORRECTION }.`when`(getUseCase).get(anyQuery())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.businessNumber").value("1234567891"))
            .andExpect(jsonPath("$.data.performanceLookupFailed").value(true))
            .andExpect(jsonPath("$.data.businessNumberCorrection").doesNotExist())
    }

    @Test
    fun `소유권 masking과 stale 제안은 각각 공통 404와 NOT_READY 409로 반환한다`() {
        givenAuthentication()
        doThrow(MateException(CompanyRegistrationProposalErrorCode.NOT_FOUND))
            .doThrow(MateException(CompanyRegistrationProposalErrorCode.NOT_READY))
            .`when`(getUseCase)
            .get(anyQuery())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("COMPANY_REGISTRATION_PROPOSAL_NOT_FOUND"))

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $ACCESS_TOKEN"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COMPANY_REGISTRATION_PROPOSAL_NOT_READY"))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyQuery(): GetCompanyRegistrationProposalQuery {
        any<GetCompanyRegistrationProposalQuery>()
        return GetCompanyRegistrationProposalQuery(1L, UUID.randomUUID())
    }

    private companion object {
        const val ACCESS_TOKEN = "header.payload.signature"
        val PROPOSAL_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000063")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000063")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000063")
        val PATH = "/api/v1/company-registration-proposals/$PROPOSAL_ID"
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("40000000-0000-0000-0000-000000000063"))
        val CORRECTION =
            CompanyRegistrationBusinessNumberCorrectionResult(
                currentCompanyId = 77L,
                currentCompanyName = "현재 미인증 회사",
                currentBusinessNumber = "0987654321",
                certificateBusinessNumber = "1234567891",
                decisionRequired = true,
                allowedChoices =
                    setOf(CompanyRegistrationBusinessNumberCorrectionChoice.CORRECT_CURRENT_UNVERIFIED),
            )
        val RESULT = proposalResult(CORRECTION, performanceLookupFailed = false)
        val RESULT_WITHOUT_CORRECTION = proposalResult(null, performanceLookupFailed = true)

        fun proposalResult(
            businessNumberCorrection: CompanyRegistrationBusinessNumberCorrectionResult?,
            performanceLookupFailed: Boolean,
            conflict: CompanyRegistrationConflictResult? = null,
        ) = CompanyRegistrationProposalResult(
            PROPOSAL_ID,
            1,
            DOCUMENT_ID,
            VERSION_ID,
            "1234567891",
            "테스트대표",
            "20200101",
            "(주)테스트건설",
            "서울특별시 테스트구",
            null,
            "02-0000-0000",
            CompanyRegistrationProposalPrimaryIndustryResult("4991", "금속창호공사업"),
            false,
            companyProfile(),
            performanceLookupFailed,
            CompanyRegistrationPublicInformationComparisonResult(
                SignupCompanyProfileSource.NARA_COMPANY,
                false,
                true,
            ),
            conflict = conflict,
            businessNumberCorrection = businessNumberCorrection,
        )

        fun companyProfile() =
            SignupCompanyProfileResult(
                businessNumber = "1234567891",
                businessNumberSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                companyName = "(주)테스트건설",
                representativeName = "테스트대표",
                representativeNameSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                openingDate = "20200101",
                openingDateSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                baseAddress = "서울특별시 테스트구",
                detailAddress = null,
                telephoneNumber = "02-0000-0000",
                companyInformationSource = SignupCompanyProfileSource.BUSINESS_REGISTRATION_CERTIFICATE,
                companyInformationCheckedAt = null,
                primaryIndustry = null,
                primaryIndustrySource = null,
                registeredIndustries =
                    listOf(
                        SignupRegisteredIndustryResult(7L, "4991", "금속창호공사업"),
                        SignupRegisteredIndustryResult(8L, "1440", "토공사업"),
                    ),
                capability =
                    SignupCompanyCapabilityResult(
                        amountKrw = null,
                        assessmentYear = null,
                        representativeLicenseStatus = SignupCompanyEvidenceStatus.UNKNOWN,
                        source = null,
                        sourceSnapshotDate = null,
                    ),
                certifications =
                    ProcurementCompanyCertificationType.entries.associateWith {
                        SignupCompanyCertificationResult(SignupCompanyEvidenceStatus.UNKNOWN, null, null)
                    },
                telephoneNumberSource = SignupCompanyProfileSource.NARA_COMPANY,
            )
    }
}
