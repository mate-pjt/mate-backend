package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicCertificationResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.DeleteCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyCapabilityAssessmentUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyPublicCertificationUseCase
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyProfileManualErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyProfileManualController::class)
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
class CompanyProfileManualControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var createCapability: CreateCompanyCapabilityAssessmentUseCase

    @MockitoBean
    private lateinit var updateCapability: UpdateCompanyCapabilityAssessmentUseCase

    @MockitoBean
    private lateinit var deleteCapability: DeleteCompanyCapabilityAssessmentUseCase

    @MockitoBean
    private lateinit var updateCertification: UpdateCompanyPublicCertificationUseCase

    @Test
    fun `JWT가 없으면 manual use case 전에 401이다`() {
        mockMvc
            .perform(
                post(CAPABILITY_PATH).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY),
            ).andExpect(status().isUnauthorized)

        verifyNoInteractions(createCapability, updateCapability, deleteCapability, updateCertification)
    }

    @Test
    fun `capability create update delete는 201 200 204와 no-store를 반환한다`() {
        givenAuthentication()
        doAnswer { CAPABILITY_RESULT }.`when`(createCapability).create(anyCreateCommand())
        doAnswer { CAPABILITY_RESULT.copy(version = 2L) }.`when`(updateCapability).update(anyUpdateCommand())

        mockMvc
            .perform(authenticated(post(CAPABILITY_PATH)).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
            .andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.assessmentId").value(ASSESSMENT_ID.toString()))
            .andExpect(jsonPath("$.data.version").value(1))
            .andExpect(jsonPath("$.data.provenanceType").value("ADMIN_MANUAL"))

        mockMvc
            .perform(authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID")).contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(2))

        mockMvc
            .perform(authenticated(delete("$CAPABILITY_PATH/$ASSESSMENT_ID")))
            .andExpect(status().isNoContent)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    @Test
    fun `capability representativeLicense true와 explicit null은 command로 손실 없이 전달된다`() {
        givenAuthentication()
        var created: CreateCompanyCapabilityAssessmentCommand? = null
        var updated: UpdateCompanyCapabilityAssessmentCommand? = null
        doAnswer { invocation ->
            created = invocation.getArgument(0)
            CAPABILITY_RESULT.copy(representativeLicense = true)
        }.`when`(createCapability).create(anyCreateCommand())
        doAnswer { invocation ->
            updated = invocation.getArgument(0)
            CAPABILITY_RESULT.copy(version = 2L, representativeLicense = null)
        }.`when`(updateCapability).update(anyUpdateCommand())

        mockMvc
            .perform(authenticated(post(CAPABILITY_PATH)).contentType(MediaType.APPLICATION_JSON).content(CREATE_BODY))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.representativeLicense").value(true))
        mockMvc
            .perform(authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID")).contentType(MediaType.APPLICATION_JSON).content(UPDATE_BODY))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.representativeLicense").doesNotExist())

        assertThat(created?.representativeLicense).isTrue()
        assertThat(updated?.representativeLicense).isNull()
    }

    @Test
    fun `capability representativeLicense key 누락은 create update 모두 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()

        mockMvc
            .perform(
                authenticated(post(CAPABILITY_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"industryId":1,"assessmentSubjectName":"토공사","amountKrw":100,"assessmentYear":2025}"""),
            ).andExpect(status().isBadRequest)
        mockMvc
            .perform(
                authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"amountKrw":200,"assessmentYear":null,"expectedVersion":1}"""),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(createCapability, updateCapability)
    }

    @Test
    fun `capability create representativeLicense 문자열 타입은 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()
        doAnswer { CAPABILITY_RESULT }.`when`(createCapability).create(anyCreateCommand())

        mockMvc
            .perform(
                authenticated(post(CAPABILITY_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"industryId":1,"assessmentSubjectName":"토공사","amountKrw":100,"assessmentYear":2025,"representativeLicense":"true"}""",
                    ),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(createCapability)
    }

    @Test
    fun `capability update representativeLicense 문자열 타입은 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()
        doAnswer { CAPABILITY_RESULT.copy(version = 2L) }.`when`(updateCapability).update(anyUpdateCommand())

        mockMvc
            .perform(
                authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"amountKrw":200,"assessmentYear":null,"representativeLicense":"false","expectedVersion":1}""",
                    ),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(updateCapability)
    }

    @Test
    fun `capability expectedVersion zero는 validation을 통과해 domain conflict 409다`() {
        givenAuthentication()
        var captured: UpdateCompanyCapabilityAssessmentCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            throw MateException(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT)
        }.`when`(updateCapability).update(anyUpdateCommand())

        mockMvc
            .perform(
                authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"amountKrw":200,"assessmentYear":null,"representativeLicense":false,"expectedVersion":0}"""),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value(CompanyProfileManualErrorCode.CAPABILITY_VERSION_CONFLICT.code))

        assertThat(captured?.expectedVersion).isZero()
        assertThat(captured?.representativeLicense).isFalse()
    }

    @Test
    fun `capability expectedVersion 음수는 validation 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()

        mockMvc
            .perform(
                authenticated(patch("$CAPABILITY_PATH/$ASSESSMENT_ID"))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"amountKrw":200,"assessmentYear":null,"representativeLicense":false,"expectedVersion":-1}"""),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(updateCapability)
    }

    @Test
    fun `certification explicit null은 실제 Jackson에서 UNKNOWN command로 전달된다`() {
        givenAuthentication()
        var captured: UpdateCompanyPublicCertificationCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            CERTIFICATION_RESULT
        }.`when`(updateCertification).update(anyCertificationCommand())

        mockMvc
            .perform(
                authenticated(patch(CERTIFICATION_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"value":null,"expectedVersion":0}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("UNKNOWN"))
            .andExpect(jsonPath("$.data.version").value(1))

        assertThat(captured?.value).isNull()
        assertThat(captured?.expectedVersion).isZero()
    }

    @Test
    fun `certification value key 누락은 실제 Jackson에서 400이고 use case를 호출하지 않는다`() {
        givenAuthentication()

        mockMvc
            .perform(
                authenticated(patch(CERTIFICATION_PATH))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"expectedVersion":0}"""),
            ).andExpect(status().isBadRequest)

        verifyNoInteractions(updateCertification)
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun authenticated(builder: org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder) =
        builder.header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCreateCommand(): CreateCompanyCapabilityAssessmentCommand {
        any<CreateCompanyCapabilityAssessmentCommand>()
        return CreateCompanyCapabilityAssessmentCommand(1L, 1L, 1L, "placeholder", BigDecimal.ZERO, null, null)
    }

    private fun anyUpdateCommand(): UpdateCompanyCapabilityAssessmentCommand {
        any<UpdateCompanyCapabilityAssessmentCommand>()
        return UpdateCompanyCapabilityAssessmentCommand(1L, 1L, UUID.randomUUID(), BigDecimal.ZERO, null, null, 1L)
    }

    private fun anyCertificationCommand(): UpdateCompanyPublicCertificationCommand {
        any<UpdateCompanyPublicCertificationCommand>()
        return UpdateCompanyPublicCertificationCommand(1L, 1L, ProcurementCompanyCertificationType.WOMEN_OWNED, null, 0L)
    }

    private companion object {
        const val TOKEN = "header.payload.signature"
        const val CAPABILITY_PATH = "/api/v1/companies/77/construction-capability-assessments"
        const val CERTIFICATION_PATH = "/api/v1/companies/77/public-certifications/WOMEN_OWNED"
        const val CREATE_BODY =
            """{"industryId":1,"assessmentSubjectName":"토공사","amountKrw":100,"assessmentYear":2025,"representativeLicense":true}"""
        const val UPDATE_BODY = """{"amountKrw":200,"assessmentYear":null,"representativeLicense":null,"expectedVersion":1}"""
        val ASSESSMENT_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000010")
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        val PRINCIPAL = AccountPrincipal(42L, UUID.fromString("20000000-0000-0000-0000-000000000010"))
        val CAPABILITY_RESULT =
            CompanyConstructionCapabilityAssessmentResult(
                ASSESSMENT_ID,
                1L,
                "토공사",
                BigDecimal("100"),
                2025,
                null,
                null,
                CompanyProfileValueSource.ADMIN_MANUAL,
            )
        val CERTIFICATION_RESULT =
            CompanyPublicCertificationResult(
                ProcurementCompanyCertificationType.WOMEN_OWNED,
                CompanyProfileCertificationStatus.UNKNOWN,
                1L,
                CompanyProfileValueSource.ADMIN_MANUAL,
                null,
                NOW,
            )
    }
}
