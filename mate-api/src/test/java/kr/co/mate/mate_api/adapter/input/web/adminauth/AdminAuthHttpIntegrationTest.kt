package kr.co.mate.mate_api.adapter.input.web.adminauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI

private const val ADMIN_ORIGIN = "http://localhost:5173"
private const val CALLBACK = "$ADMIN_ORIGIN/api/v1/admin/auth/google/callback"

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-auth-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.auth.admin.google-redirect-uri=$CALLBACK",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminAuthHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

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
        createAccount("super@example.com", "SUPER_ADMIN")
        createAccount("op@example.com", "OPERATOR")
    }

    @Test
    fun activeAdminLogsInWithGoogleAndGetsAnHttpOnlySessionCookieForTheAdminSite() {
        val start = mvc.perform(get("$AUTH/authorizations").param("returnTo", "/bid-notices")).andExpect(status().isFound).andReturn()
        assertThat(start.response.redirectedUrl).startsWith("https://accounts.google.com/").contains("redirect_uri=$CALLBACK")
        assertThat(setCookie(start, ATTEMPT)).contains("Path=/api/v1/admin/auth/google", "HttpOnly", "SameSite=Lax")

        val callback = callback(start, "Super@Example.com")

        assertThat(callback.response.redirectedUrl).isEqualTo("$ADMIN_ORIGIN/bid-notices")
        assertThat(setCookie(callback, SESSION)).contains("Path=/api/v1/admin", "HttpOnly", "SameSite=Strict")
        assertThat(setCookie(callback, ATTEMPT)).contains("Max-Age=0")
        assertThat(lastExchange?.redirectUri).isEqualTo(URI(CALLBACK))
        mvc
            .perform(get("/api/v1/admin/me").cookie(session(callback)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.id").value(1))
            .andExpect(jsonPath("$.data.email").value("super@example.com"))
            .andExpect(jsonPath("$.data.role").value("SUPER_ADMIN"))
    }

    @Test
    fun emailThatIsNotAnActiveAdminIsSentBackToLoginWithoutASession() {
        val callback = login("stranger@example.com")

        assertThat(callback.response.redirectedUrl).isEqualTo("$ADMIN_ORIGIN/login?error=ADMIN_ACCESS_DENIED")
        assertThat(callback.response.getCookie(SESSION)).isNull()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isZero()
    }

    @Test
    fun roleDecidesAccountManagementAndCookieChangesNeedTheAdminOrigin() {
        val operator = session(login("op@example.com"))
        val superAdmin = session(login("super@example.com"))

        mvc.perform(get(ACCOUNTS).cookie(operator)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("C005"))
        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isOk)
        mvc.perform(get(ACCOUNTS).cookie(superAdmin)).andExpect(status().isOk)

        mvc
            .perform(disableOperator().cookie(superAdmin))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_ORIGIN"))
        mvc.perform(disableOperator().cookie(superAdmin).header(HttpHeaders.ORIGIN, "https://evil.example")).andExpect(status().isForbidden)
        mvc
            .perform(disableOperator().cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("DISABLED"))
        assertThat(jdbc.queryForObject("SELECT actor_principal FROM admin_account_events ORDER BY id DESC LIMIT 1", String::class.java))
            .isEqualTo("admin-account:1")

        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("C004"))
        // 사용 중지가 세션 행 자체를 끝냈는지, 다시 사용으로 바꿔도 옛 세션이 살아나지 않는지 확인한다.
        val openSessions = "SELECT count(*) FROM admin_sessions WHERE admin_account_id = 2 AND revoked_at IS NULL"
        assertThat(jdbc.queryForObject(openSessions, Long::class.java)).isZero()
        mvc
            .perform(
                patch("$ACCOUNTS/2")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"status":"ACTIVE"}""")
                    .cookie(superAdmin)
                    .header(HttpHeaders.ORIGIN, ADMIN_ORIGIN),
            ).andExpect(status().isOk)
        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isUnauthorized)
    }

    @Test
    fun logoutNeedsTheAdminOriginAndEndsTheSession() {
        val superAdmin = session(login("super@example.com"))

        mvc.perform(post("/api/v1/admin/auth/logout").cookie(superAdmin)).andExpect(status().isForbidden)
        val logout =
            mvc
                .perform(post("/api/v1/admin/auth/logout").cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.loggedOut").value(true))
                .andReturn()
        assertThat(setCookie(logout, SESSION)).contains("Max-Age=0")

        mvc
            .perform(get("/api/v1/admin/me").cookie(superAdmin))
            .andExpect(status().isUnauthorized)
            .andExpect(jsonPath("$.code").value("C004"))
    }

    @Test
    fun anyAuthorizationOtherThanTheInternalTokenIsRejectedAndTheInternalTokenStillWorks() {
        val superAdmin = session(login("super@example.com"))

        mvc
            .perform(get(OTHER_ADMIN_GET).header(HttpHeaders.AUTHORIZATION, "Bearer synthetic.user.jwt"))
            .andExpect(status().isUnauthorized)
        mvc
            .perform(get(ACCOUNTS).cookie(superAdmin).header(HttpHeaders.AUTHORIZATION, "Bearer synthetic.user.jwt"))
            .andExpect(status().isUnauthorized)
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, INTERNAL)).andExpect(status().isOk)
        mvc.perform(get("/api/v1/admin/me").header(HttpHeaders.AUTHORIZATION, INTERNAL)).andExpect(status().isForbidden)
    }

    private fun login(email: String): MvcResult = callback(mvc.perform(get("$AUTH/authorizations")).andReturn(), email)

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

    private fun disableOperator(): MockHttpServletRequestBuilder =
        patch("$ACCOUNTS/2").contentType(MediaType.APPLICATION_JSON).content("""{"status":"DISABLED"}""")

    private fun createAccount(
        email: String,
        role: String,
    ) {
        mvc
            .perform(
                post(ACCOUNTS)
                    .header(HttpHeaders.AUTHORIZATION, INTERNAL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"email":"$email","role":"$role"}"""),
            ).andExpect(status().isCreated)
    }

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
        const val ACCOUNTS = "/api/v1/admin/admin-accounts"
        const val OTHER_ADMIN_GET = "/api/v1/admin/bid-notice-deadline-reminder-rules"
        const val ATTEMPT = "mate_admin_oauth_attempt"
        const val SESSION = "mate_admin_session"
        const val INTERNAL = "Bearer admin-auth-synthetic-internal"
    }
}
