package kr.co.mate.mate_api.adapter.input.web.feedback

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.feedback.SubmitFeedbackUseCase
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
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
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(FeedbackController::class)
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
class FeedbackControllerTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var submitFeedback: SubmitFeedbackUseCase

    @Test
    fun `로그인하지 않은 요청은 의견 접수 전에 거절한다`() {
        mockMvc
            .perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(submitFeedback)
    }

    @Test
    fun `로그인한 계정으로만 의견을 보내고 응답에 본문과 계정 정보를 싣지 않는다`() {
        authenticate()
        val key = UUID.randomUUID()
        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .header("Idempotency-Key", key)
                    .queryParam("accountId", "99")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY),
            ).andExpect(status().isCreated)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(content().string("""{"isSuccess":true}"""))
        verify(submitFeedback).submit(42L, key, "의견입니다")
    }

    @Test
    fun `접수 키를 생략하면 새 의견으로 접수한다`() {
        authenticate()
        mockMvc
            .perform(
                post(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(BODY),
            ).andExpect(status().isCreated)
    }

    @Test
    fun `접수 키가 비어 있거나 UUID 형식이 아니면 의견을 저장하지 않는다`() {
        authenticate()
        listOf("", "   ", "invalid", "1-2-3-4-5").forEach { key ->
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }
        verifyNoInteractions(submitFeedback)
    }

    @Test
    fun `문자열이 아닌 의견은 공통 입력 오류로 응답한다`() {
        authenticate()
        listOf("{}", """{"message":null}""", """{"message":123}""").forEach { body ->
            mockMvc
                .perform(
                    post(PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }
        verifyNoInteractions(submitFeedback)
    }

    private fun authenticate() {
        doAnswer { AccountPrincipal(42L, UUID.randomUUID()) }
            .`when`(authentication)
            .authenticate(any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val PATH = "/api/v1/feedback"
        const val BODY = """{"message":"의견입니다"}"""
    }
}
