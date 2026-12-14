package kr.co.mate.mate_api.adapter.input.web.account

import kr.co.mate.mate_api.application.port.input.account.WithdrawAccountUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.global.config.AuthenticationCorsConfiguration
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

@WebMvcTest(AccountWithdrawalController::class)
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
class AccountWithdrawalControllerTest {
    @Autowired private lateinit var mvc: MockMvc

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase

    @MockitoBean private lateinit var withdrawal: WithdrawAccountUseCase

    private val principal = AccountPrincipal(77L, UUID.randomUUID())
    private val path = "/api/v1/me/withdrawal"
    private val valid = """{"acknowledged":true,"confirmation":"확인했어요"}"""

    @Test
    fun `로그인하지 않으면 탈퇴할 수 없다`() {
        mvc
            .perform(post(path).contentType(MediaType.APPLICATION_JSON).content(valid))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(withdrawal)
    }

    @Test
    fun `체크와 문구가 정확해야 하며 계정 지정은 거부한다`() {
        authenticate()
        listOf(
            """{"acknowledged":false,"confirmation":"확인했어요"}""",
            """{"acknowledged":"true","confirmation":"확인했어요"}""",
            """{"acknowledged":true,"confirmation":"확인했어요 "}""",
            """{"acknowledged":true,"confirmation":"확인했어요","accountId":78}""",
            """{"acknowledged":true}""",
        ).forEach { body ->
            mvc
                .perform(request(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("C001"))
        }
        verifyNoInteractions(withdrawal)
    }

    @Test
    fun `토큰 본인만 탈퇴하고 다른 탭의 갱신 쿠키를 덮어쓰지 않는다`() {
        authenticate()
        mvc
            .perform(request(valid))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
        verify(withdrawal).withdraw(principal)
    }

    @Test
    fun `관리자 인계가 필요하면 성공으로 응답하지 않는다`() {
        authenticate()
        doThrow(MateException(CompanyMembershipErrorCode.LAST_ADMIN_REQUIRED)).`when`(withdrawal).withdraw(principal)
        mvc
            .perform(request(valid))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CM006"))
    }

    @Test
    fun `로그인 처리와 충돌한 탈퇴는 소속 충돌과 구분되는 코드를 반환한다`() {
        authenticate()
        doThrow(MateException(GlobalErrorCode.RESOURCE_CONFLICT)).`when`(withdrawal).withdraw(principal)
        mvc
            .perform(request(valid))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("C007"))
            .andExpect(jsonPath("$.isSuccess").value(false))
    }

    private fun request(body: String) =
        post(path)
            .header(HttpHeaders.AUTHORIZATION, "Bearer header.payload.signature")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)

    private fun authenticate() {
        doAnswer { principal }.`when`(authentication).authenticate(anyAccessCommand())
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }
}
