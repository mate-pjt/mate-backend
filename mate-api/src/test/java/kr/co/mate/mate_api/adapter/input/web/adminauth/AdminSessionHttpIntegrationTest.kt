package kr.co.mate.mate_api.adapter.input.web.adminauth

import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI

private const val ADMIN_ORIGIN = "http://localhost:5173"

/** 세션은 HTTP 입구 없이 [AdminSessionUseCase.issue]로 만든다. 로그인 입구는 다음 PR에서 더한다. */
@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-session-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.auth.admin.admin-origin=$ADMIN_ORIGIN",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminSessionHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var sessions: AdminSessionUseCase

    @BeforeEach
    fun prepare() {
        jdbc.execute(
            "TRUNCATE admin_login_attempts, admin_sessions, admin_account_credentials, admin_account_events, admin_accounts RESTART IDENTITY",
        )
        createAccount("super@example.invalid", "SUPER_ADMIN")
        createAccount("op@example.invalid", "OPERATOR")
    }

    @Test
    fun superAdminCookieReadsMeAndManagesAccounts() {
        val superAdmin = session("super@example.invalid")

        mvc
            .perform(get(ME).cookie(superAdmin))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.id").value(1))
            .andExpect(jsonPath("$.data.email").value("super@example.invalid"))
            .andExpect(jsonPath("$.data.role").value("SUPER_ADMIN"))
        mvc.perform(get(ACCOUNTS).cookie(superAdmin)).andExpect(status().isOk)
    }

    @Test
    fun operatorCannotManageAccountsAndCookieChangesNeedTheAdminOrigin() {
        val operator = session("op@example.invalid")
        val superAdmin = session("super@example.invalid")

        mvc.perform(get(ACCOUNTS).cookie(operator)).andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("C005"))
        mvc.perform(get(URI.create("/api/v1/admin/%61dmin-accounts")).cookie(operator)).andExpect(status().isForbidden)
        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isOk)
        mvc
            .perform(changeOperator("DISABLED").cookie(operator))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_ORIGIN"))
        mvc
            .perform(
                changeOperator("DISABLED").cookie(superAdmin).header(HttpHeaders.ORIGIN, "https://evil.example"),
            ).andExpect(status().isForbidden)
    }

    @Test
    fun onlyASuperAdminSessionFromTheAdminOriginIssuesTemporaryPasswords() {
        val operator = session("op@example.invalid")
        val superAdmin = session("super@example.invalid")

        mvc
            .perform(post(TEMPORARY_PASSWORD).cookie(operator).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("C005"))
        mvc
            .perform(post(TEMPORARY_PASSWORD).cookie(superAdmin))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("INVALID_REQUEST_ORIGIN"))
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_account_credentials", Long::class.java)).isZero()

        mvc
            .perform(post(TEMPORARY_PASSWORD).cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.temporaryPassword").isString)
        assertThat(jdbc.queryForObject("SELECT actor_principal FROM admin_account_events ORDER BY id DESC LIMIT 1", String::class.java))
            .isEqualTo("admin-account:1")
    }

    @Test
    fun disablingEndsTheSessionAndReEnablingDoesNotRevive() {
        val operator = session("op@example.invalid")
        val superAdmin = session("super@example.invalid")

        mvc
            .perform(changeOperator("DISABLED").cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("DISABLED"))
        assertThat(jdbc.queryForObject("SELECT actor_principal FROM admin_account_events ORDER BY id DESC LIMIT 1", String::class.java))
            .isEqualTo("admin-account:1")
        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("C004"))

        mvc.perform(changeOperator("ACTIVE").cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN)).andExpect(status().isOk)
        mvc.perform(get(OTHER_ADMIN_GET).cookie(operator)).andExpect(status().isUnauthorized)
    }

    @Test
    fun logoutNeedsTheAdminOriginAndEndsTheSession() {
        val superAdmin = session("super@example.invalid")

        mvc.perform(post(LOGOUT).cookie(superAdmin)).andExpect(status().isForbidden)
        val logout =
            mvc
                .perform(post(LOGOUT).cookie(superAdmin).header(HttpHeaders.ORIGIN, ADMIN_ORIGIN))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.loggedOut").value(true))
                .andReturn()
        assertThat(logout.response.getHeaders(HttpHeaders.SET_COOKIE).single { it.startsWith("$SESSION=") }).contains("Max-Age=0")
        mvc.perform(get(ME).cookie(superAdmin)).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("C004"))
    }

    @Test
    fun onlyTheInternalTokenOrAnAdminSessionIsAccepted() {
        val superAdmin = session("super@example.invalid")

        mvc.perform(get(OTHER_ADMIN_GET).header(HttpHeaders.AUTHORIZATION, "Bearer synthetic.user.jwt")).andExpect(status().isUnauthorized)
        mvc
            .perform(get(ACCOUNTS).cookie(superAdmin).header(HttpHeaders.AUTHORIZATION, "Bearer synthetic.user.jwt"))
            .andExpect(status().isUnauthorized)
        mvc.perform(get(ACCOUNTS).header(HttpHeaders.AUTHORIZATION, INTERNAL)).andExpect(status().isOk)
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, INTERNAL)).andExpect(status().isForbidden)
    }

    private fun session(email: String): Cookie = Cookie(SESSION, requireNotNull(sessions.issue(email)).token)

    private fun changeOperator(status: String): MockHttpServletRequestBuilder =
        patch("$ACCOUNTS/2").contentType(MediaType.APPLICATION_JSON).content("""{"status":"$status"}""")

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

    private companion object {
        const val ME = "/api/v1/admin/me"
        const val LOGOUT = "/api/v1/admin/auth/logout"
        const val ACCOUNTS = "/api/v1/admin/admin-accounts"
        const val TEMPORARY_PASSWORD = "$ACCOUNTS/2/temporary-password"
        const val OTHER_ADMIN_GET = "/api/v1/admin/bid-notice-deadline-reminder-rules"
        const val SESSION = "mate_admin_session"
        const val INTERNAL = "Bearer admin-session-synthetic-internal"
    }
}
