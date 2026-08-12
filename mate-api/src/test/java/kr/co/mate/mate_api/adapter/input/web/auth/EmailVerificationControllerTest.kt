package kr.co.mate.mate_api.adapter.input.web.auth

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationConfirmedResult
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationIssuedResult
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationRequestCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationResendCommand
import kr.co.mate.mate_api.application.port.input.auth.EmailVerificationUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(EmailVerificationController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class EmailVerificationControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: EmailVerificationUseCase

    @MockitoBean
    private lateinit var clientIpResolver: ClientIpResolver

    @BeforeEach
    fun setUpClientIpResolver() {
        doReturn(CLIENT_IP).`when`(clientIpResolver).resolve(anyServletRequest())
    }

    @Test
    fun `approved request resend and confirm API contracts are preserved`() {
        var requested: EmailVerificationRequestCommand? = null
        var resent: EmailVerificationResendCommand? = null
        var confirmed: EmailVerificationConfirmCommand? = null
        doAnswer { invocation ->
            requested = invocation.getArgument(0)
            ISSUED
        }.`when`(useCase).request(anyRequest())
        doAnswer { invocation ->
            resent = invocation.getArgument(0)
            ISSUED
        }.`when`(useCase).resend(anyResend())
        doAnswer { invocation ->
            confirmed = invocation.getArgument(0)
            EmailVerificationConfirmedResult("opaque-token", 600)
        }.`when`(useCase).confirm(anyConfirm())

        mockMvc
            .perform(
                post("/api/v1/auth/email-verifications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"user@example.com"}"""),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.verificationId").value(ID.toString()))
            .andExpect(jsonPath("$.data.expiresInSeconds").value(180))
            .andExpect(jsonPath("$.data.resendAfterSeconds").value(60))

        mockMvc
            .perform(post("/api/v1/auth/email-verifications/$ID/resend"))
            .andExpect(status().isCreated)

        mockMvc
            .perform(
                post("/api/v1/auth/email-verifications/$ID/confirm")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"code":"0123"}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.signupToken").value("opaque-token"))
            .andExpect(jsonPath("$.data.expiresInSeconds").value(600))
        assertThat(requested?.clientIp).isEqualTo(CLIENT_IP)
        assertThat(resent?.clientIp).isEqualTo(CLIENT_IP)
        assertThat(confirmed?.clientIp).isEqualTo(CLIENT_IP)
        assertThat(confirmed?.code).isEqualTo("0123")
    }

    @Test
    fun `numeric code is invalid and rate limit includes header and body field`() {
        mockMvc
            .perform(
                post("/api/v1/auth/email-verifications/$ID/confirm")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"code":123}"""),
            ).andExpect(status().isBadRequest)

        doAnswer { throw MateException(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED, 42) }
            .`when`(useCase)
            .request(anyRequest())
        mockMvc
            .perform(
                post("/api/v1/auth/email-verifications")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"user@example.com"}"""),
            ).andExpect(status().isTooManyRequests)
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "42"))
            .andExpect(jsonPath("$.retryAfterSeconds").value(42))
    }

    private fun anyRequest(): EmailVerificationRequestCommand {
        org.mockito.ArgumentMatchers.any<EmailVerificationRequestCommand>()
        return EmailVerificationRequestCommand(Email.of("matcher@example.com"), "127.0.0.1")
    }

    private fun anyResend(): EmailVerificationResendCommand {
        org.mockito.ArgumentMatchers.any<EmailVerificationResendCommand>()
        return EmailVerificationResendCommand(ID, "127.0.0.1")
    }

    private fun anyConfirm(): EmailVerificationConfirmCommand {
        org.mockito.ArgumentMatchers.any<EmailVerificationConfirmCommand>()
        return EmailVerificationConfirmCommand(ID, "0000", "127.0.0.1")
    }

    private fun anyServletRequest(): HttpServletRequest {
        org.mockito.ArgumentMatchers.any<HttpServletRequest>()
        return MockHttpServletRequest()
    }

    companion object {
        private const val CLIENT_IP = "203.0.113.10"
        private val ID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        private val ISSUED = EmailVerificationIssuedResult(ID, 180, 60)
    }
}
