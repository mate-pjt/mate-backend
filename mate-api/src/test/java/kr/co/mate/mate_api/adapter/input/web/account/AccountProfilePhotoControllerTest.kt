package kr.co.mate.mate_api.adapter.input.web.account

import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoResult
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUploadSessionResult
import kr.co.mate.mate_api.application.port.input.account.AccountProfilePhotoUseCase
import kr.co.mate.mate_api.application.port.input.account.CreateAccountProfilePhotoUploadSessionCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companydocument.CompanyDocumentUploadTicket
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AccountProfilePhotoErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(AccountProfilePhotoController::class)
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
class AccountProfilePhotoControllerTest {
    @Autowired
    private lateinit var mvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var photos: AccountProfilePhotoUseCase

    private val path = "/api/v1/me/profile-photo"
    private val uploadId = UUID.randomUUID()
    private val auth = "Bearer header.payload.signature"
    private val body = """{"uploadId":"$uploadId"}"""

    @Test
    fun `로그인 없이 업로드 주소를 받거나 교체할 수 없다`() {
        mvc.perform(post("$path/upload-sessions").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized)
        verifyNoInteractions(photos)
    }

    @Test
    fun `본인 업로드 주소와 새 사진 주소는 모두 캐시하지 않는다`() {
        givenAuthentication()
        val sha = "0".repeat(64)
        doAnswer {
            val command = it.getArgument<CreateAccountProfilePhotoUploadSessionCommand>(0)
            assertThat(command.accountId).isEqualTo(7L)
            assertThat(command.sha256).isEqualTo(sha)
            AccountProfilePhotoUploadSessionResult(
                uploadId,
                CompanyDocumentUploadTicket("PUT", "https://example.test/put", emptyMap(), OffsetDateTime.parse("2026-12-13T12:00:00Z")),
            )
        }.`when`(photos).createUploadSession(anyPhotoCommand())
        `when`(photos.replace(7L, uploadId)).thenReturn(AccountProfilePhotoResult("https://example.test/photo"))

        mvc
            .perform(
                post("$path/upload-sessions")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header(HttpHeaders.AUTHORIZATION, auth)
                    .content("""{"contentType":"image/png","sizeBytes":128,"sha256":"$sha"}"""),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.uploadId").value(uploadId.toString()))
            .andExpect(jsonPath("$.data.upload.method").value("PUT"))
        mvc
            .perform(put(path).contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, auth).content(body))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.profileImageUrl").value("https://example.test/photo"))
    }

    @Test
    fun `내가 올리지 않은 번호를 확정하면 파일 정보를 주지 않는다`() {
        givenAuthentication()
        `when`(photos.replace(7L, uploadId)).thenThrow(MateException(AccountProfilePhotoErrorCode.UPLOAD_INVALID))

        mvc
            .perform(put(path).contentType(MediaType.APPLICATION_JSON).header(HttpHeaders.AUTHORIZATION, auth).content(body))
            .andExpect(status().isUnprocessableEntity)
            .andExpect(jsonPath("$.code").value("ACCOUNT_PROFILE_PHOTO_UPLOAD_INVALID"))
    }

    private fun givenAuthentication() {
        doAnswer { AccountPrincipal(7L, UUID.randomUUID()) }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }

    private fun anyPhotoCommand(): CreateAccountProfilePhotoUploadSessionCommand {
        any<CreateAccountProfilePhotoUploadSessionCommand>()
        return CreateAccountProfilePhotoUploadSessionCommand(7L, "image/png", 1L, "0".repeat(64))
    }
}
