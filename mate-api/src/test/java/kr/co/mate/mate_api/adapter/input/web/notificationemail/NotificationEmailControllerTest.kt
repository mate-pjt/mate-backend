package kr.co.mate.mate_api.adapter.input.web.notificationemail

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ChangeNotificationEmailRecipientUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ConfirmNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.GetNotificationEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailSettingResult
import kr.co.mate.mate_api.application.port.input.notificationemail.NotificationEmailVerificationResult
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.ResendNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationCommand
import kr.co.mate.mate_api.application.port.input.notificationemail.StartNotificationEmailVerificationUseCase
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.domain.notificationemail.NotificationEmailRecipientType
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NotificationEmailErrorCode
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(NotificationEmailController::class)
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
class NotificationEmailControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean
    private lateinit var getSetting: GetNotificationEmailSettingUseCase

    @MockitoBean
    private lateinit var changeRecipient: ChangeNotificationEmailRecipientUseCase

    @MockitoBean
    private lateinit var startVerification: StartNotificationEmailVerificationUseCase

    @MockitoBean
    private lateinit var resendVerification: ResendNotificationEmailVerificationUseCase

    @MockitoBean
    private lateinit var confirmVerification: ConfirmNotificationEmailVerificationUseCase

    @Test
    fun `JWT가 없으면 모든 알림 이메일 API를 use case 전에 거부한다`() {
        mockMvc
            .perform(get(SETTING_PATH))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        mockMvc
            .perform(patch(SETTING_PATH).contentType(MediaType.APPLICATION_JSON).content(CHANGE_REQUEST))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        mockMvc
            .perform(post(VERIFICATION_PATH).contentType(MediaType.APPLICATION_JSON).content(START_REQUEST))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))

        verifyNoInteractions(getSetting, changeRecipient, startVerification, resendVerification, confirmVerification)
    }

    @Test
    fun `설정 조회와 변경은 이메일 snapshot과 선택 수신처를 no-store로 반환한다`() {
        givenAuthentication()
        doAnswer { setting() }
            .`when`(getSetting)
            .get(any(GetNotificationEmailSettingCommand::class.java) ?: GetNotificationEmailSettingCommand(ACCOUNT_ID))
        doAnswer { setting(NotificationEmailRecipientType.ALTERNATE_EMAIL) }
            .`when`(changeRecipient)
            .change(
                any(ChangeNotificationEmailRecipientCommand::class.java)
                    ?: ChangeNotificationEmailRecipientCommand(ACCOUNT_ID, NotificationEmailRecipientType.ALTERNATE_EMAIL),
            )

        mockMvc
            .perform(get(SETTING_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"))
            .andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.signupEmail").value("signup@example.com"))
            .andExpect(jsonPath("$.data.recipientEmail").value("signup@example.com"))
        mockMvc
            .perform(
                patch(SETTING_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(CHANGE_REQUEST),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.recipientType").value("ALTERNATE_EMAIL"))
            .andExpect(jsonPath("$.data.recipientEmail").value("alternate@example.com"))
    }

    @Test
    fun `인증 시작과 확인은 공개 ID 시각과 검증된 설정만 반환한다`() {
        givenAuthentication()
        doAnswer { NotificationEmailVerificationResult(VERIFICATION_ID, EXPIRES_AT, RESEND_AVAILABLE_AT) }
            .`when`(startVerification)
            .start(
                any(StartNotificationEmailVerificationCommand::class.java)
                    ?: StartNotificationEmailVerificationCommand(ACCOUNT_ID, ALTERNATE_EMAIL),
            )
        doAnswer { NotificationEmailVerificationResult(NEW_VERIFICATION_ID, EXPIRES_AT, RESEND_AVAILABLE_AT) }
            .`when`(resendVerification)
            .resend(
                any(ResendNotificationEmailVerificationCommand::class.java)
                    ?: ResendNotificationEmailVerificationCommand(ACCOUNT_ID, VERIFICATION_ID),
            )
        doAnswer { setting(NotificationEmailRecipientType.ALTERNATE_EMAIL) }
            .`when`(confirmVerification)
            .confirm(
                any(ConfirmNotificationEmailVerificationCommand::class.java)
                    ?: ConfirmNotificationEmailVerificationCommand(ACCOUNT_ID, VERIFICATION_ID, "0172"),
            )

        mockMvc
            .perform(
                post(VERIFICATION_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(START_REQUEST),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.verificationId").value(VERIFICATION_ID.toString()))
            .andExpect(jsonPath("$.data.expiresAt").value(EXPIRES_AT_JSON))
            .andExpect(jsonPath("$.data.code").doesNotExist())
        mockMvc
            .perform(
                post("$VERIFICATION_PATH/$VERIFICATION_ID/resend")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN"),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.verificationId").value(NEW_VERIFICATION_ID.toString()))
        mockMvc
            .perform(
                post("$VERIFICATION_PATH/$VERIFICATION_ID/confirm")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(CONFIRM_REQUEST),
            ).andExpect(status().isOk)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.data.recipientType").value("ALTERNATE_EMAIL"))
    }

    @Test
    fun `인증 요청 입력은 이메일과 네 자리 숫자 형식을 use case 전에 검증한다`() {
        givenAuthentication()
        listOf("{}", """{"email":"not-an-email"}""").forEach { body ->
            mockMvc
                .perform(
                    post(VERIFICATION_PATH)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }
        listOf("{}", """{"code":"123"}""", """{"code":"12a4"}""").forEach { body ->
            mockMvc
                .perform(
                    post("$VERIFICATION_PATH/$VERIFICATION_ID/confirm")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.code").value(GlobalErrorCode.INVALID_INPUT_VALUE.code))
        }
        verifyNoInteractions(startVerification, confirmVerification)
    }

    @Test
    fun `60초 cooldown은 429 body와 Retry-After header로 공개한다`() {
        givenAuthentication()
        doAnswer { throw MateException(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON, 37) }
            .`when`(startVerification)
            .start(
                any(StartNotificationEmailVerificationCommand::class.java)
                    ?: StartNotificationEmailVerificationCommand(ACCOUNT_ID, ALTERNATE_EMAIL),
            )

        mockMvc
            .perform(
                post(VERIFICATION_PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $TOKEN")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(START_REQUEST),
            ).andExpect(status().isTooManyRequests)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "37"))
            .andExpect(jsonPath("$.code").value(NotificationEmailErrorCode.VERIFICATION_RESEND_TOO_SOON.code))
            .andExpect(jsonPath("$.retryAfterSeconds").value(37))
    }

    private fun givenAuthentication() {
        doAnswer { PRINCIPAL }
            .`when`(authentication)
            .authenticate(any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand(TOKEN))
    }

    private fun setting(recipientType: NotificationEmailRecipientType = NotificationEmailRecipientType.SIGNUP_EMAIL) =
        NotificationEmailSettingResult(
            SIGNUP_EMAIL,
            ALTERNATE_EMAIL,
            recipientType,
            if (recipientType == NotificationEmailRecipientType.SIGNUP_EMAIL) SIGNUP_EMAIL else ALTERNATE_EMAIL,
        )

    private companion object {
        const val ACCOUNT_ID = 172L
        const val TOKEN = "header.payload.signature"
        const val SETTING_PATH = "/api/v1/me/notification-email-settings"
        const val VERIFICATION_PATH = "/api/v1/me/notification-email-verifications"
        const val CHANGE_REQUEST = """{"recipientType":"ALTERNATE_EMAIL"}"""
        const val START_REQUEST = """{"email":"alternate@example.com"}"""
        const val CONFIRM_REQUEST = """{"code":"0172"}"""
        const val EXPIRES_AT_JSON = "2026-08-30T15:03:00+09:00"
        val VERIFICATION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000172")
        val NEW_VERIFICATION_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000173")
        val PRINCIPAL = AccountPrincipal(ACCOUNT_ID, UUID.fromString("00000000-0000-0000-0000-000000000171"))
        val SIGNUP_EMAIL: Email = Email.of("signup@example.com")
        val ALTERNATE_EMAIL: Email = Email.of("alternate@example.com")
        val EXPIRES_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:03:00+09:00")
        val RESEND_AVAILABLE_AT: OffsetDateTime = OffsetDateTime.parse("2026-08-30T15:01:00+09:00")
    }
}
