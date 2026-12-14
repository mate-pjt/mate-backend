package kr.co.mate.mate_api.adapter.input.web.notificationsetting

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSetting
import kr.co.mate.mate_api.application.port.input.notificationsetting.NotificationSettingUseCase
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.OffsetDateTime
import java.util.UUID

@WebMvcTest(NotificationSettingController::class)
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    NotificationSettingNoStoreFilter::class,
)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=test-placeholder",
        "mate.internal-api.token-required=true",
        "mate.auth.http.frontend-origin=https://app.mate.example",
        "mate.auth.http.allowed-frontend-origins[0]=https://app.mate.example",
        "mate.auth.http.refresh-cookie-secure=true",
        "mate.auth.http.refresh-origin-required=true",
    ],
)
class NotificationSettingControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var settings: NotificationSettingUseCase

    @Test
    fun `인증 없는 요청은 no-store 401을 반환한다`() {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        verifyNoInteractions(settings)
    }

    @Test
    fun `인증된 계정의 설정을 조회하고 지정 필드만 변경한다`() {
        authenticate()
        val nightAt = OffsetDateTime.parse("2026-11-11T01:23:45Z")
        val detailAt = OffsetDateTime.parse("2026-11-12T02:34:56Z")
        doAnswer { NotificationSetting(true, false, null, nightAt) }.`when`(settings).get(178)
        doAnswer { NotificationSetting(false, false, detailAt, nightAt) }.`when`(settings).change(178, false, null)
        mvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer placeholder"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.detailAlertsEnabled").value(true))
            .andExpect(jsonPath("$.data.nightAlertsEnabled").value(false))
            .andExpect(jsonPath("$.data.detailAlertsChangedAt").value(nullValue()))
            .andExpect(jsonPath("$.data.nightAlertsChangedAt").value("2026-11-11T01:23:45Z"))
        mvc
            .perform(
                patch(PATH)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer placeholder")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"detailAlertsEnabled\":false}"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.detailAlertsEnabled").value(false))
            .andExpect(jsonPath("$.data.detailAlertsChangedAt").value("2026-11-12T02:34:56Z"))
            .andExpect(jsonPath("$.data.nightAlertsChangedAt").value("2026-11-11T01:23:45Z"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        verify(settings).change(178, false, null)
    }

    @Test
    fun `빈 설정과 null 문자열 숫자는 입력 오류다`() {
        authenticate()
        listOf("{}", "{\"nightAlertsEnabled\":null}", "{\"detailAlertsEnabled\":\"false\"}", "{\"nightAlertsEnabled\":1}")
            .forEach { body ->
                mvc
                    .perform(
                        patch(PATH)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer placeholder")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body),
                    ).andExpect(status().isBadRequest)
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            }
        verifyNoInteractions(settings)
    }

    private fun authenticate() {
        doAnswer { AccountPrincipal(178, UUID.fromString("00000000-0000-0000-0000-000000000178")) }
            .`when`(authentication)
            .authenticate(any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val PATH = "/api/v1/me/notification-settings"
    }
}
