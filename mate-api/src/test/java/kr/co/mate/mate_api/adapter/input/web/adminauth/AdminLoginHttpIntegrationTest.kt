package kr.co.mate.mate_api.adapter.input.web.adminauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.application.service.adminauth.AdminLoginCompletionService
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.util.UUID

private const val ADMIN_ORIGIN = "http://localhost:5173"
private const val CALLBACK = "$ADMIN_ORIGIN/api/v1/admin/auth/google/callback"

/** Google 호출만 대역이고 HTTP·보안 filter·서비스·PostgreSQL은 실제 경로다. */
@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-login-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.auth.admin.google-redirect-uri=$CALLBACK",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminLoginHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var completion: AdminLoginCompletionService

    @MockitoBean private lateinit var google: GoogleOAuthPort

    private var lastState: String? = null
    private var lastExchange: GoogleCodeExchangeCommand? = null

    @BeforeEach
    fun prepare() {
        jdbc.execute("TRUNCATE admin_sessions, admin_account_events, admin_accounts RESTART IDENTITY")
        `when`(google.buildAuthorizationUri(anyUriCommand())).thenAnswer { invocation ->
            val command = invocation.getArgument<GoogleAuthorizationUriCommand>(0)
            lastState = command.state
            URI("https://accounts.google.com/o/oauth2/v2/auth?redirect_uri=${command.redirectUri}")
        }
        mvc
            .perform(
                post("/api/v1/admin/admin-accounts")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer admin-login-synthetic-internal")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"super@example.invalid","role":"SUPER_ADMIN"}"""),
            ).andExpect(status().isCreated)
    }

    @Test
    fun activeAdminLogsInWithGoogleAndGetsAnHttpOnlySessionCookieForTheAdminSite() {
        val start = mvc.perform(get("$AUTH/authorizations").param("returnTo", "/bid-notices")).andExpect(status().isFound).andReturn()
        assertThat(start.response.redirectedUrl).startsWith("https://accounts.google.com/").contains("redirect_uri=$CALLBACK")
        assertThat(start.response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
        assertThat(start.response.getHeader("Referrer-Policy")).isEqualTo("no-referrer")
        assertThat(setCookie(start, ATTEMPT)).contains("Path=/api/v1/admin/auth/google", "HttpOnly", "SameSite=Lax")
        assertThat(
            jdbc.queryForObject(
                "SELECT purpose FROM oauth_authorization_transactions ORDER BY created_at DESC LIMIT 1",
                String::class.java,
            ),
        ).isEqualTo("ADMIN_LOGIN")

        val callback = callback(start, "Super@Example.invalid")

        assertThat(callback.response.redirectedUrl).isEqualTo("$ADMIN_ORIGIN/bid-notices")
        assertThat(setCookie(callback, SESSION)).contains("Path=/api/v1/admin", "HttpOnly", "SameSite=Strict")
        assertThat(setCookie(callback, ATTEMPT)).contains("Max-Age=0")
        assertThat(lastExchange?.redirectUri).isEqualTo(URI(CALLBACK))
        assertThat(
            jdbc.queryForObject("SELECT status FROM oauth_authorization_transactions ORDER BY created_at DESC LIMIT 1", String::class.java),
        ).isEqualTo("COMPLETED")
        mvc
            .perform(get("/api/v1/admin/me").cookie(session(callback)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.email").value("super@example.invalid"))
            .andExpect(jsonPath("$.data.role").value("SUPER_ADMIN"))
    }

    @Test
    fun emailThatIsNotAnActiveAdminIsSentBackToLoginWithoutASession() {
        val callback = callback(mvc.perform(get("$AUTH/authorizations")).andReturn(), "stranger@example.invalid")

        assertThat(callback.response.redirectedUrl).isEqualTo("$ADMIN_ORIGIN/login?error=ADMIN_ACCESS_DENIED")
        assertThat(callback.response.getCookie(SESSION)).isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isZero()
    }

    @Test
    fun theSameCallbackCannotBeUsedTwice() {
        val start = mvc.perform(get("$AUTH/authorizations")).andReturn()
        callback(start, "super@example.invalid")

        val again = callback(start, "super@example.invalid")

        assertThat(again.response.redirectedUrl).isEqualTo("$ADMIN_ORIGIN/login?error=OAUTH_REQUEST_INVALID")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isEqualTo(1)
    }

    @Test
    fun sessionIsRolledBackWhenTheAttemptCannotBeCompleted() {
        assertThrows<MateException> { completion.complete(UUID.randomUUID(), "super@example.invalid") }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isZero()
    }

    private fun callback(
        start: MvcResult,
        email: String,
    ): MvcResult {
        val attempt = requireNotNull(start.response.getCookie(ATTEMPT)).value
        `when`(google.exchangeAndVerify(anyExchangeCommand())).thenAnswer { invocation ->
            lastExchange = invocation.getArgument(0)
            GoogleOAuthIdentity(SocialSubject.of("synthetic-subject"), Email.of(email), null, null)
        }
        return mvc
            .perform(
                get("$AUTH/callback")
                    .param("code", "synthetic-code")
                    .param("state", requireNotNull(lastState))
                    .cookie(Cookie(ATTEMPT, attempt)),
            ).andExpect(status().isFound)
            .andReturn()
    }

    private fun session(result: MvcResult): Cookie = Cookie(SESSION, requireNotNull(result.response.getCookie(SESSION)).value)

    private fun setCookie(
        result: MvcResult,
        name: String,
    ): String = result.response.getHeaders(HttpHeaders.SET_COOKIE).single { it.startsWith("$name=") }

    private fun anyUriCommand(): GoogleAuthorizationUriCommand {
        any<GoogleAuthorizationUriCommand>()
        return GoogleAuthorizationUriCommand("s", "n", "c")
    }

    private fun anyExchangeCommand(): GoogleCodeExchangeCommand {
        any<GoogleCodeExchangeCommand>()
        return GoogleCodeExchangeCommand("c", "v", "n")
    }

    private companion object {
        const val AUTH = "/api/v1/admin/auth/google"
        const val ATTEMPT = "mate_admin_oauth_attempt"
        const val SESSION = "mate_admin_session"
    }
}

/** 관리자 콜백 주소를 설정하지 않은 서버(기본값)는 로그인 입구가 닫혀 있다. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminLoginNotConfiguredHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Test
    fun startAndCallbackAreNotFoundWithoutTheAdminCallbackSetting() {
        mvc
            .perform(get("/api/v1/admin/auth/google/authorizations"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_NOT_CONFIGURED"))
        mvc
            .perform(get("/api/v1/admin/auth/google/callback").param("code", "c").param("state", "s"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("ADMIN_LOGIN_NOT_CONFIGURED"))
    }
}
