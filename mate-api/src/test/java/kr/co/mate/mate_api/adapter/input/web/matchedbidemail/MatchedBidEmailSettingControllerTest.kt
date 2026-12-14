package kr.co.mate.mate_api.adapter.input.web.matchedbidemail

import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingCommand
import kr.co.mate.mate_api.application.port.input.matchedbidemail.ChangeMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.GetMatchedBidEmailSettingUseCase
import kr.co.mate.mate_api.application.port.input.matchedbidemail.MatchedBidEmailSettingResult
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.AccountErrorCode
import kr.co.mate.mate_api.global.exception.MateException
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

@WebMvcTest(MatchedBidEmailSettingController::class)
@Import(
    SecurityConfig::class,
    AuthenticationCorsConfiguration::class,
    UserApiSecurityConfiguration::class,
    MatchedBidEmailNoStoreFilter::class,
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
class MatchedBidEmailSettingControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var getSetting: GetMatchedBidEmailSettingUseCase

    @MockitoBean private lateinit var changeSetting: ChangeMatchedBidEmailSettingUseCase

    @Test
    fun `인증 없는 GET PATCH는 no-store 401이며 use case를 호출하지 않는다`() {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized).andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        mvc
            .perform(patch(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":true}"))
            .andExpect(status().isUnauthorized)
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        verifyNoInteractions(getSetting, changeSetting)
    }

    @Test
    fun `누락 null 숫자 문자열 배열 객체는 false로 변환하지 않고 C001 no-store로 거부한다`() {
        authenticate()
        listOf(
            "{}",
            "{\"enabled\":null}",
            "{\"enabled\":0}",
            "{\"enabled\":1}",
            "{\"enabled\":\"false\"}",
            "{\"enabled\":[]}",
            "{\"enabled\":{}}",
        ).forEach { body ->
            mvc
                .perform(
                    patch(
                        PATH,
                    ).header(HttpHeaders.AUTHORIZATION, "Bearer placeholder").contentType(MediaType.APPLICATION_JSON).content(body),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        }
        verifyNoInteractions(changeSetting)
    }

    @Test
    fun `GET PATCH는 본인 계정과 boolean만 전달하고 CommonResponse로 응답한다`() {
        authenticate()
        val changedAt = OffsetDateTime.parse("2026-11-12T11:23:34Z")
        doAnswer { MatchedBidEmailSettingResult(false, null) }.`when`(getSetting).get(178)
        mvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer placeholder"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.enabled").value(false))
            .andExpect(jsonPath("$.data.changedAt").value(nullValue()))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
        listOf(true, false).forEach { enabled ->
            doAnswer { MatchedBidEmailSettingResult(enabled, changedAt) }
                .`when`(changeSetting)
                .change(ChangeMatchedBidEmailSettingCommand(178, enabled))
            mvc
                .perform(
                    patch(
                        PATH,
                    ).header(
                        HttpHeaders.AUTHORIZATION,
                        "Bearer placeholder",
                    ).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":$enabled}"),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.data.enabled").value(enabled))
                .andExpect(jsonPath("$.data.changedAt").value("2026-11-12T11:23:34Z"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            verify(changeSetting).change(ChangeMatchedBidEmailSettingCommand(178, enabled))
        }
        verify(getSetting).get(178)
    }

    @Test
    fun `계정 업무 실패도 기존 오류 코드와 no-store를 보존한다`() {
        authenticate()
        doAnswer { throw MateException(AccountErrorCode.ACCOUNT_NOT_ACTIVE) }.`when`(getSetting).get(178)
        mvc
            .perform(get(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer placeholder"))
            .andExpect(jsonPath("$.code").value(AccountErrorCode.ACCOUNT_NOT_ACTIVE.code))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
    }

    private fun authenticate() {
        doAnswer { AccountPrincipal(178, UUID.fromString("00000000-0000-0000-0000-000000000178")) }
            .`when`(authentication)
            .authenticate(any(AccessAuthenticationCommand::class.java) ?: AccessAuthenticationCommand("placeholder"))
    }

    private companion object {
        const val PATH = "/api/v1/me/matched-bid-notice-email-settings"
    }
}
