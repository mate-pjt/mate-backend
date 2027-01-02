package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityIndustryResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileDataStatusesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformancesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesUseCase
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyCapabilitySummary
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeDisplayStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyProfileQueryController::class)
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
class CompanyProfileQueryControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var capabilityUseCase: GetCompanyConstructionCapabilityAssessmentsUseCase

    @MockitoBean
    private lateinit var certificationUseCase: GetCompanyPublicCertificationsUseCase

    @MockitoBean
    private lateinit var performanceUseCase: GetCompanyPublicProcurementPerformancesUseCase

    @MockitoBean
    private lateinit var dataStatusUseCase: GetCompanyProfileDataStatusesUseCase

    @Test
    fun `JWT가 없으면 세 profile use case 전에 401이다`() {
        listOf(CAPABILITY_PATH, CERTIFICATION_PATH, PERFORMANCE_PATH, DATA_STATUS_PATH).forEach {
            mockMvc.perform(get(it)).andExpect(status().isUnauthorized)
        }
        verifyNoInteractions(capabilityUseCase, certificationUseCase, performanceUseCase, dataStatusUseCase)
    }

    @Test
    fun `ADMIN profile 조회는 no-store와 typed redacted response를 반환한다`() {
        givenAuthentication()
        doAnswer { CAPABILITY_RESULT }.`when`(capabilityUseCase).get(anyCapabilityCommand())
        doAnswer { CERTIFICATION_RESULT }.`when`(certificationUseCase).get(anyCertificationCommand())
        doAnswer { PERFORMANCE_RESULT }.`when`(performanceUseCase).get(anyPerformanceCommand())

        mockMvc
            .perform(get(CAPABILITY_PATH).param("asOf", "2026-08-15").header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.representativeStatus").value("SELECTED"))
            .andExpect(jsonPath("$.data.representativeAssessmentId").value(ASSESSMENT_ID.toString()))
            .andExpect(jsonPath("$.data.industries[0].assessments[0].version").value(3))
            .andExpect(jsonPath("$.data.industries[0].assessments[0].representativeLicense").value(true))
            .andExpect(jsonPath("$.data.industries[0].assessments[0].amountKrw").value(300))
            .andExpect(jsonPath("$.data.summary.amountKrw").value(300))
            .andExpect(jsonPath("$.data.summary.representativeLicenseStatus").value("YES"))
            .andExpect(jsonPath("$.data.unmappedObservationCount").value(1))

        mockMvc
            .perform(get(CERTIFICATION_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.items[0].type").value("WOMEN_OWNED"))
            .andExpect(jsonPath("$.data.items[0].status").value("UNKNOWN"))
            .andExpect(jsonPath("$.data.items[0].version").value(0))
            .andExpect(jsonPath("$.data.items[0].source").value(nullValue()))

        val performanceBody =
            mockMvc
                .perform(
                    get(PERFORMANCE_PATH)
                        .param("fromYear", "2021")
                        .param("toYear", "2026")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"),
                ).andExpect(status().isOk)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.data.items[0].periodType").value("CURRENT_YTD"))
                .andExpect(jsonPath("$.data.items[0].constructionContractAmountKrw").value(400))
                .andReturn()
                .response
                .contentAsString
        assertThat(performanceBody).doesNotContain("businessNumber", "companyName", "rawRow", "sourceData")
    }

    @Test
    fun `자료 최신 상태는 세 묶음 상태만 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer {
            CompanyProfileDataStatusesResult(
                CompanyProfileDataStatus.COLLECTING,
                CompanyProfileDataStatus.NEW_DATA_PENDING,
                CompanyProfileDataStatus.NONE,
            )
        }.`when`(dataStatusUseCase).get(anyDataStatusCommand())

        mockMvc
            .perform(get(DATA_STATUS_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.length()").value(3))
            .andExpect(jsonPath("$.data.constructionCapability").value("COLLECTING"))
            .andExpect(jsonPath("$.data.publicCertification").value("NEW_DATA_PENDING"))
            .andExpect(jsonPath("$.data.publicProcurementPerformance").value("NONE"))
        verify(dataStatusUseCase).get(GetCompanyProfileDataStatusesCommand(42, 77))
    }

    @Test
    fun `자료 최신 상태도 회사 권한이 없으면 403이다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) }
            .`when`(dataStatusUseCase)
            .get(anyDataStatusCommand())

        mockMvc
            .perform(get(DATA_STATUS_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `non admin과 cross-company는 기존 membership 403을 유지한다`() {
        givenAuthentication()
        doAnswer { throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN) }
            .`when`(capabilityUseCase)
            .get(anyCapabilityCommand())

        mockMvc
            .perform(get(CAPABILITY_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `잘못된 asOf binding과 performance range query error는 400이다`() {
        givenAuthentication()

        mockMvc
            .perform(
                get(CAPABILITY_PATH)
                    .param("asOf", "2026-02-30")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"),
            ).andExpect(status().isBadRequest)
        verifyNoInteractions(capabilityUseCase)

        doAnswer { throw MateException(CompanyProfileQueryErrorCode.INVALID_PERFORMANCE_YEAR_RANGE) }
            .`when`(performanceUseCase)
            .get(anyPerformanceCommand())
        mockMvc
            .perform(
                get(PERFORMANCE_PATH)
                    .param("fromYear", "2027")
                    .param("toYear", "2026")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"),
            ).andExpect(status().isBadRequest)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCapabilityCommand(): GetCompanyConstructionCapabilityAssessmentsCommand {
        any<GetCompanyConstructionCapabilityAssessmentsCommand>()
        return GetCompanyConstructionCapabilityAssessmentsCommand(1, 1, null)
    }

    private fun anyCertificationCommand(): GetCompanyPublicCertificationsCommand {
        any<GetCompanyPublicCertificationsCommand>()
        return GetCompanyPublicCertificationsCommand(1, 1)
    }

    private fun anyPerformanceCommand(): GetCompanyPublicProcurementPerformancesCommand {
        any<GetCompanyPublicProcurementPerformancesCommand>()
        return GetCompanyPublicProcurementPerformancesCommand(1, 1, null, null)
    }

    private fun anyDataStatusCommand(): GetCompanyProfileDataStatusesCommand {
        any<GetCompanyProfileDataStatusesCommand>()
        return GetCompanyProfileDataStatusesCommand(1, 1)
    }

    private companion object {
        const val TOKEN = "header.payload.signature"
        const val BASE_PATH = "/api/v1/companies/77"
        const val CAPABILITY_PATH = "$BASE_PATH/construction-capability-assessments"
        const val CERTIFICATION_PATH = "$BASE_PATH/public-certifications"
        const val PERFORMANCE_PATH = "$BASE_PATH/public-procurement-performances"
        const val DATA_STATUS_PATH = "$BASE_PATH/profile-data-statuses"
        val ASSESSMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000062")
        val PRINCIPAL = AccountPrincipal(42, UUID.fromString("20000000-0000-0000-0000-000000000062"))
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        val CAPABILITY_RESULT =
            CompanyConstructionCapabilityAssessmentsResult(
                LocalDate.of(2026, 8, 15),
                CompanyProfileRepresentativeDisplayStatus.SELECTED,
                ASSESSMENT_ID,
                CompanyCapabilitySummary(BigDecimal("300"), null, SignupCompanyEvidenceStatus.YES),
                listOf(
                    CompanyConstructionCapabilityIndustryResult(
                        1,
                        "4989",
                        "지반조성ㆍ포장공사업",
                        listOf(
                            CompanyConstructionCapabilityAssessmentResult(
                                ASSESSMENT_ID,
                                3L,
                                "토공사",
                                BigDecimal("300"),
                                null,
                                true,
                                LocalDate.of(2026, 2, 20),
                                CompanyProfileValueSource.AUTO_INITIAL,
                            ),
                        ),
                    ),
                ),
                1,
            )
        val CERTIFICATION_RESULT =
            CompanyPublicCertificationsResult(
                listOf(
                    CompanyPublicCertificationResult(
                        ProcurementCompanyCertificationType.WOMEN_OWNED,
                        CompanyProfileCertificationStatus.UNKNOWN,
                        0L,
                        null,
                        null,
                        null,
                    ),
                ),
            )
        val PERFORMANCE_RESULT =
            CompanyPublicProcurementPerformancesResult(
                2021,
                2026,
                listOf(
                    CompanyPublicProcurementPerformanceResult(
                        2026,
                        PublicProcurementPerformancePeriodType.CURRENT_YTD,
                        LocalDate.of(2026, 1, 1),
                        LocalDate.of(2026, 8, 31),
                        BigDecimal("4"),
                        BigDecimal("400"),
                        "전체",
                        NOW,
                    ),
                ),
            )
    }
}
