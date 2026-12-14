package kr.co.mate.mate_api.adapter.input.web.companyprofile

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileAddressResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfilePrimaryIndustryResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyBasicProfileResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyContactInformationUpdateResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfilePhotoUploadSessionResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfilePhotoUploadSessionUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyBasicProfileUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.ReplaceCompanyProfilePhotoUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyBasicInformationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.UpdateCompanyContactInformationUseCase
import kr.co.mate.mate_api.domain.companyprofile.CompanyBasicInformationAddress
import kr.co.mate.mate_api.domain.companyregistration.CompanyVerificationStatus
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.nullValue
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(CompanyBasicProfileController::class, CompanyProfilePhotoController::class)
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
class CompanyBasicProfileControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var useCase: GetCompanyBasicProfileUseCase

    @MockitoBean
    private lateinit var updateContactInformation: UpdateCompanyContactInformationUseCase

    @MockitoBean
    private lateinit var updateBasicInformation: UpdateCompanyBasicInformationUseCase

    @MockitoBean
    private lateinit var createPhotoUploadSession: CreateCompanyProfilePhotoUploadSessionUseCase

    @MockitoBean
    private lateinit var replacePhoto: ReplaceCompanyProfilePhotoUseCase

    @Test
    fun `JWT가 없으면 기본 profile use case 전에 401이다`() {
        mockMvc.perform(get(PATH)).andExpect(status().isUnauthorized)

        verifyNoInteractions(useCase)
    }

    @Test
    fun `저장된 기본 정보와 current 주 업종을 no-store CommonResponse로 반환한다`() {
        givenAuthentication()
        doAnswer { RESULT }.`when`(useCase).get(anyCommand())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.companyId").value(COMPANY_ID))
            .andExpect(jsonPath("$.data.companyName").value("메이트건설"))
            .andExpect(jsonPath("$.data.businessNumber").value("1234567890"))
            .andExpect(jsonPath("$.data.representativeName").value(nullValue()))
            .andExpect(jsonPath("$.data.verificationStatus").value("UNVERIFIED"))
            .andExpect(jsonPath("$.data.address.zipCode").value("04524"))
            .andExpect(jsonPath("$.data.address.detailAddress").value(nullValue()))
            .andExpect(jsonPath("$.data.telephoneNumber").value("02-1234-5678"))
            .andExpect(jsonPath("$.data.establishedYear").value(nullValue()))
            .andExpect(jsonPath("$.data.openingDate").value("2009-02-15"))
            .andExpect(jsonPath("$.data.primaryIndustry.code").value("4989"))
            .andExpect(jsonPath("$.data.primaryIndustry.name").value("지반조성ㆍ포장공사업"))
            .andExpect(jsonPath("$.data.primaryIndustries[0].code").value("4989"))
            .andExpect(jsonPath("$.data.primaryIndustries[1].code").value("4991"))
            .andExpect(jsonPath("$.data.registrationRepresentativeLicense").value(false))
            .andExpect(jsonPath("$.data.updatedAt").value("2026-08-28T10:00:00+09:00"))
            .andExpect(jsonPath("$.data.profilePhotoUrl").value(PHOTO_URL))
    }

    @Test
    fun `주소와 주 업종이 없으면 null로 반환한다`() {
        givenAuthentication()
        doAnswer { RESULT.copy(address = null, primaryIndustry = null) }.`when`(useCase).get(anyCommand())

        mockMvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.address").value(nullValue()))
            .andExpect(jsonPath("$.data.primaryIndustry").value(nullValue()))
    }

    @Test
    fun `JWT가 없으면 연락처 수정 use case 전에 401이다`() {
        mockMvc
            .perform(
                patch(CONTACT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"telephoneNumber":"02-1234-5678"}"""),
            ).andExpect(status().isUnauthorized)

        verifyNoInteractions(updateContactInformation)
    }

    @Test
    fun `전화번호 raw 값을 command로 전달하고 저장 결과만 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<UpdateCompanyContactInformationCommand>(0)
            assertThat(command.accountId).isEqualTo(PRINCIPAL.accountId)
            assertThat(command.companyId).isEqualTo(COMPANY_ID)
            assertThat(command.rawTelephoneNumber).isEqualTo(" 02-1234-5678 ")
            CONTACT_RESULT
        }.`when`(updateContactInformation).update(anyUpdateCommand())

        mockMvc
            .perform(
                patch(CONTACT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content("""{"telephoneNumber":" 02-1234-5678 "}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.telephoneNumber").value("02-1234-5678"))
            .andExpect(jsonPath("$.data.updatedAt").value("2026-08-28T11:00:00+09:00"))
            .andExpect(jsonPath("$.data.companyId").doesNotExist())
    }

    @Test
    fun `explicit null은 비우기 요청으로 전달하고 key 누락은 binding 400이다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<UpdateCompanyContactInformationCommand>(0)
            assertThat(command.rawTelephoneNumber).isNull()
            CONTACT_RESULT.copy(telephoneNumber = null)
        }.`when`(updateContactInformation).update(anyUpdateCommand())

        mockMvc
            .perform(
                patch(CONTACT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content("""{"telephoneNumber":null}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.telephoneNumber").value(nullValue()))

        mockMvc
            .perform(
                patch(CONTACT_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content("{}"),
            ).andExpect(status().isBadRequest)
    }

    @Test
    fun `JWT가 없으면 기본 정보 편집 use case 전에 401이다`() {
        mockMvc
            .perform(put(BASIC_INFORMATION_PATH).contentType(MediaType.APPLICATION_JSON).content(BASIC_INFORMATION_BODY))
            .andExpect(status().isUnauthorized)

        verifyNoInteractions(updateBasicInformation)
    }

    @Test
    fun `기본 정보 편집 입력을 command로 전달하고 저장된 기본 정보 전체를 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<UpdateCompanyBasicInformationCommand>(0)
            assertThat(command.accountId).isEqualTo(PRINCIPAL.accountId)
            assertThat(command.companyId).isEqualTo(COMPANY_ID)
            assertThat(command.rawIndustryCodes).containsExactly("4989", " 4991")
            assertThat(command.rawPrimaryIndustryCode).isEqualTo("4991")
            assertThat(command.rawAddress).isEqualTo(CompanyBasicInformationAddress("04524", "서울시 중구", null))
            assertThat(command.openingDate).isEqualTo(LocalDate.parse("2009-02-15"))
            RESULT
        }.`when`(updateBasicInformation).update(anyBasicInformationCommand())

        mockMvc
            .perform(
                put(BASIC_INFORMATION_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content(BASIC_INFORMATION_BODY),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.companyId").value(COMPANY_ID))
            .andExpect(jsonPath("$.data.primaryIndustry.code").value("4989"))
            .andExpect(jsonPath("$.data.primaryIndustries[1].code").value("4991"))
            .andExpect(jsonPath("$.data.openingDate").value("2009-02-15"))
    }

    @Test
    fun `주소와 개업일 null은 비우기로, 업종 배열의 null은 빈 코드로 전달한다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<UpdateCompanyBasicInformationCommand>(0)
            assertThat(command.rawAddress).isNull()
            assertThat(command.openingDate).isNull()
            assertThat(command.rawIndustryCodes).containsExactly("4989", "")
            RESULT
        }.`when`(updateBasicInformation).update(anyBasicInformationCommand())

        mockMvc
            .perform(
                put(BASIC_INFORMATION_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content(
                        """{"industryCodes":["4989",null],"primaryIndustryCode":"4989","address":null,"openingDate":null}""",
                    ),
            ).andExpect(status().isOk)
    }

    @Test
    fun `기본 정보 편집의 key 누락이나 날짜 형식 오류는 use case 전에 400이다`() {
        givenAuthentication()
        listOf(
            """{"industryCodes":["4989"],"primaryIndustryCode":"4989","address":null}""",
            """{"primaryIndustryCode":"4989","address":null,"openingDate":null}""",
            """{"industryCodes":["4989"],"primaryIndustryCode":"4989","address":null,"openingDate":"2009-02"}""",
        ).forEach { body ->
            mockMvc
                .perform(
                    put(BASIC_INFORMATION_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .content(body),
                ).andExpect(status().isBadRequest)
        }

        verifyNoInteractions(updateBasicInformation)
    }

    @Test
    fun `JWT가 없으면 사진 업로드 세션과 교체 use case 전에 401이다`() {
        mockMvc
            .perform(post(PHOTO_SESSION_PATH).contentType(MediaType.APPLICATION_JSON).content(PHOTO_SESSION_BODY))
            .andExpect(status().isUnauthorized)
        mockMvc
            .perform(put(PHOTO_PATH).contentType(MediaType.APPLICATION_JSON).content(PHOTO_REPLACE_BODY))
            .andExpect(status().isUnauthorized)

        verifyNoInteractions(createPhotoUploadSession, replacePhoto)
    }

    @Test
    fun `사진 파일 정보를 command로 전달하고 업로드 ID와 PUT 정보를 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<CreateCompanyProfilePhotoUploadSessionCommand>(0)
            assertThat(command.accountId).isEqualTo(PRINCIPAL.accountId)
            assertThat(command.companyId).isEqualTo(COMPANY_ID)
            assertThat(command.contentType).isEqualTo("image/png")
            assertThat(command.sizeBytes).isEqualTo(1024L)
            assertThat(command.sha256).isEqualTo(SHA256)
            CompanyProfilePhotoUploadSessionResult(
                UPLOAD_ID,
                CompanyDocumentUploadTicket(
                    "PUT",
                    "https://storage.example.invalid/upload",
                    mapOf("Content-Type" to "image/png"),
                    OffsetDateTime.parse("2026-12-05T10:10:00+09:00"),
                ),
            )
        }.`when`(createPhotoUploadSession).create(anyPhotoSessionCommand())

        mockMvc
            .perform(
                post(PHOTO_SESSION_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content(PHOTO_SESSION_BODY),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.uploadId").value(UPLOAD_ID.toString()))
            .andExpect(jsonPath("$.data.upload.method").value("PUT"))
            .andExpect(jsonPath("$.data.upload.url").value("https://storage.example.invalid/upload"))
            .andExpect(jsonPath("$.data.upload.headers['Content-Type']").value("image/png"))
            .andExpect(jsonPath("$.data.upload.expiresAt").value("2026-12-05T10:10:00+09:00"))
    }

    @Test
    fun `사진 교체는 업로드 ID를 전달하고 기본 정보 전체를 반환하며 uploadId가 없거나 UUID가 아니면 400이다`() {
        givenAuthentication()
        doAnswer { invocation ->
            val command = invocation.getArgument<ReplaceCompanyProfilePhotoCommand>(0)
            assertThat(command).isEqualTo(ReplaceCompanyProfilePhotoCommand(PRINCIPAL.accountId, COMPANY_ID, UPLOAD_ID))
            RESULT
        }.`when`(replacePhoto).replace(anyPhotoReplaceCommand())

        mockMvc
            .perform(
                put(PHOTO_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .content(PHOTO_REPLACE_BODY),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.companyId").value(COMPANY_ID))
            .andExpect(jsonPath("$.data.profilePhotoUrl").value(PHOTO_URL))

        listOf("{}", """{"uploadId":"not-a-uuid"}""").forEach { body ->
            mockMvc
                .perform(
                    put(PHOTO_PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .content(body),
                ).andExpect(status().isBadRequest)
        }
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyCommand(): GetCompanyBasicProfileCommand {
        any<GetCompanyBasicProfileCommand>()
        return GetCompanyBasicProfileCommand(1, 1)
    }

    private fun anyUpdateCommand(): UpdateCompanyContactInformationCommand {
        any<UpdateCompanyContactInformationCommand>()
        return UpdateCompanyContactInformationCommand(1, 1, null)
    }

    private fun anyPhotoSessionCommand(): CreateCompanyProfilePhotoUploadSessionCommand {
        any<CreateCompanyProfilePhotoUploadSessionCommand>()
        return CreateCompanyProfilePhotoUploadSessionCommand(1, 1, "", 0, "")
    }

    private fun anyPhotoReplaceCommand(): ReplaceCompanyProfilePhotoCommand {
        any<ReplaceCompanyProfilePhotoCommand>()
        return ReplaceCompanyProfilePhotoCommand(1, 1, UPLOAD_ID)
    }

    private fun anyBasicInformationCommand(): UpdateCompanyBasicInformationCommand {
        any<UpdateCompanyBasicInformationCommand>()
        return UpdateCompanyBasicInformationCommand(1, 1, emptyList(), "", null, null)
    }

    private companion object {
        const val TOKEN = "header.payload.signature"
        const val COMPANY_ID = 77L
        const val PATH = "/api/v1/companies/$COMPANY_ID"
        const val CONTACT_PATH = "$PATH/contact-information"
        const val BASIC_INFORMATION_PATH = "$PATH/basic-information"
        const val PHOTO_PATH = "$PATH/profile-photo"
        const val PHOTO_SESSION_PATH = "$PHOTO_PATH/upload-sessions"
        const val PHOTO_URL = "https://storage.example.invalid/photo?signature=synthetic"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val PHOTO_SESSION_BODY = """{"contentType":"image/png","sizeBytes":1024,"sha256":"$SHA256"}"""
        val UPLOAD_ID: UUID = UUID.fromString("40000000-0000-0000-0000-000000000281")
        val PHOTO_REPLACE_BODY = """{"uploadId":"$UPLOAD_ID"}"""
        const val BASIC_INFORMATION_BODY =
            """{"industryCodes":["4989"," 4991"],"primaryIndustryCode":"4991",""" +
                """"address":{"zipCode":"04524","baseAddress":"서울시 중구","detailAddress":null},"openingDate":"2009-02-15"}"""
        val PRINCIPAL = AccountPrincipal(42, UUID.fromString("20000000-0000-0000-0000-000000000159"))
        val RESULT =
            CompanyBasicProfileResult(
                companyId = COMPANY_ID,
                companyName = "메이트건설",
                businessNumber = "1234567890",
                representativeName = null,
                verificationStatus = CompanyVerificationStatus.UNVERIFIED,
                address = CompanyBasicProfileAddressResult("04524", "서울시 중구", null),
                telephoneNumber = "02-1234-5678",
                establishedYear = null,
                openingDate = LocalDate.parse("2009-02-15"),
                profilePhotoUrl = PHOTO_URL,
                primaryIndustry = CompanyBasicProfilePrimaryIndustryResult("4989", "지반조성ㆍ포장공사업"),
                primaryIndustries =
                    listOf(
                        CompanyBasicProfilePrimaryIndustryResult("4989", "지반조성ㆍ포장공사업"),
                        CompanyBasicProfilePrimaryIndustryResult("4991", "금속창호ㆍ지붕건축물조립공사업"),
                    ),
                updatedAt = OffsetDateTime.parse("2026-08-28T10:00:00+09:00"),
                registrationRepresentativeLicense = false,
            )
        val CONTACT_RESULT =
            CompanyContactInformationUpdateResult(
                telephoneNumber = "02-1234-5678",
                updatedAt = OffsetDateTime.parse("2026-08-28T11:00:00+09:00"),
            )
    }
}
