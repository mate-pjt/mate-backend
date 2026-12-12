package kr.co.mate.mate_api.adapter.input.web.adminauth

import com.jayway.jsonpath.JsonPath
import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.adapter.input.web.auth.ClientIpResolver
import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.IssueTemporaryPasswordCommand
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginUseCase
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminCredentialPort
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val ORIGIN = "http://localhost:5173"
private const val SUPER = "super@example.invalid"
private const val NEW_PASSWORD = "correct-horse-battery"

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-login-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.auth.admin.admin-origin=$ORIGIN",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminLoginHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var accounts: AdminAccountUseCase

    @Autowired private lateinit var credentials: AdminCredentialPort

    @Autowired private lateinit var sessions: AdminSessionUseCase

    @Autowired private lateinit var transactions: TransactionTemplate

    @BeforeEach
    fun prepare() {
        jdbc.execute(
            "TRUNCATE admin_login_attempts, admin_sessions, admin_account_credentials, admin_account_events, admin_accounts RESTART IDENTITY",
        )
        jdbc.update(
            "INSERT INTO admin_accounts (email, role, status, created_by, created_at, updated_at) VALUES (?, 'SUPER_ADMIN', 'ACTIVE', 'test', now(), now())",
            SUPER,
        )
    }

    @Test
    fun temporaryPasswordMustBeChangedThenTheNewPasswordLogsIn() {
        val temporary = issueTemporary()

        val required = login(SUPER, temporary)
        assertThat(required.response.status).isEqualTo(403)
        assertThat(code(required)).isEqualTo("ADMIN_PASSWORD_CHANGE_REQUIRED")
        assertThat(required.response.getHeader(HttpHeaders.SET_COOKIE)).isNull()

        val weak = initialPassword(SUPER, temporary, "super-horse-battery")
        assertThat(weak.response.status).isEqualTo(400)
        assertThat(code(weak)).isEqualTo("ADMIN_PASSWORD_POLICY_VIOLATION")
        assertThat(JsonPath.read<String>(weak.response.contentAsString, "$.message")).endsWith("로그인 아이디(이메일)를 포함할 수 없습니다.")

        val completed = initialPassword(SUPER, temporary, NEW_PASSWORD)
        assertThat(completed.response.status).isEqualTo(200)
        assertThat(completed.response.getHeader(HttpHeaders.CACHE_CONTROL)).isEqualTo("no-store")
        val setCookie = completed.response.getHeader(HttpHeaders.SET_COOKIE)!!
        assertThat(setCookie).startsWith("mate_admin_session=").contains("HttpOnly", "SameSite=Strict", "Path=/api/v1/admin")
        assertThat(JsonPath.read<String>(completed.response.contentAsString, "$.data.email")).isEqualTo(SUPER)
        val cookie = Cookie("mate_admin_session", setCookie.substringAfter("=").substringBefore(";"))
        assertThat(
            mvc
                .perform(get("/api/v1/admin/me").cookie(cookie))
                .andReturn()
                .response.status,
        ).isEqualTo(200)

        assertThat(login(" Super@Example.invalid ", NEW_PASSWORD).response.status).isEqualTo(200)
        assertThat(code(login(SUPER, temporary))).isEqualTo("ADMIN_LOGIN_FAILED")
        assertThat(jdbc.queryForList("SELECT action FROM admin_account_events ORDER BY id", String::class.java))
            .containsExactly("TEMPORARY_PASSWORD_ISSUED", "PASSWORD_CHANGED")
        assertThat(jdbc.queryForList("SELECT result FROM admin_login_attempts ORDER BY id", String::class.java))
            .containsExactly("PASSWORD_CHANGE_REQUIRED", "SUCCEEDED", "SUCCEEDED", "FAILED")
    }

    @Test
    fun fiveWrongPasswordsLockTheAccountAndTheFailuresAreCommitted() {
        setPassword()
        val wrong = List(5) { login(SUPER, "wrong-password-$it") }
        val lockedWithGoodPassword = login(SUPER, NEW_PASSWORD)
        val unknown = login("nobody@example.invalid", NEW_PASSWORD)

        assertThat(wrong.map { it.response.status } + lockedWithGoodPassword.response.status).containsOnly(401)
        assertThat(bodyWithoutTrace(lockedWithGoodPassword)).isEqualTo(bodyWithoutTrace(wrong.first())).isEqualTo(bodyWithoutTrace(unknown))
        val row = jdbc.queryForMap("SELECT failed_attempt_count, locked_until > now() AS locked FROM admin_account_credentials")
        assertThat(row["failed_attempt_count"]).isEqualTo(5)
        assertThat(row["locked"]).isEqualTo(true)
        assertThat(jdbc.queryForList("SELECT DISTINCT result FROM admin_login_attempts", String::class.java))
            .containsExactlyInAnyOrder("FAILED", "LOCKED")
    }

    @Test
    fun loginNeedsTheAdminOriginAndAServerWithoutAdminOriginRejectsEverything() {
        setPassword()
        val body = """{"loginId":"$SUPER","password":"$NEW_PASSWORD"}"""

        val noOrigin = mvc.perform(post(LOGIN).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn()
        val evil =
            mvc
                .perform(
                    post(LOGIN).header(HttpHeaders.ORIGIN, "https://evil.example").contentType(MediaType.APPLICATION_JSON).content(body),
                ).andReturn()
        assertThat(listOf(noOrigin, evil).map { it.response.status }).containsOnly(403)
        assertThat(code(evil)).isEqualTo("INVALID_REQUEST_ORIGIN")

        val request = MockHttpServletRequest("POST", LOGIN).apply { addHeader(HttpHeaders.ORIGIN, ORIGIN) }
        val closed =
            AdminAuthController(
                mock(AdminSessionUseCase::class.java),
                mock(AdminLoginUseCase::class.java),
                ClientIpResolver(),
                AdminAuthProperties(),
                AuthenticationHttpProperties(ORIGIN, true, true, allowedFrontendOrigins = listOf(ORIGIN)),
            )
        assertThatThrownBy { closed.login(AdminLoginRequest(SUPER, NEW_PASSWORD), request) }
            .isInstanceOf(MateException::class.java)
            .extracting { (it as MateException).errorCode }
            .isEqualTo(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
    }

    @Test
    fun twentyFailuresFromOneIpAreRateLimitedAndDisabledAccountsCannotLogIn() {
        setPassword()
        repeat(20) { login("nobody$it@example.invalid", "wrong-password", ip = "203.0.113.9") }

        val limited = login(SUPER, NEW_PASSWORD, ip = "203.0.113.9")
        assertThat(limited.response.status).isEqualTo(429)
        assertThat(code(limited)).isEqualTo("ADMIN_LOGIN_RATE_LIMITED")
        assertThat(limited.response.getHeader(HttpHeaders.RETRY_AFTER)!!.toLong()).isBetween(1L, 900L)

        jdbc.update("UPDATE admin_accounts SET status = 'DISABLED'")
        assertThat(code(login(SUPER, NEW_PASSWORD))).isEqualTo("ADMIN_LOGIN_FAILED")
    }

    @Test
    fun temporaryPasswordIssuedWhileALoginHoldsTheRowWaitsAndEndsThatLoginSession() {
        setPassword()
        val locked = CountDownLatch(1)
        val release = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val login =
                executor.submit {
                    transactions.executeWithoutResult {
                        credentials.findByLoginIdForUpdate(SUPER)
                        sessions.issue(SUPER)
                        locked.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                    }
                }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()
            val issue = executor.submit { accounts.issueTemporaryPassword(IssueTemporaryPasswordCommand(1, "test")) }
            Thread.sleep(500)
            assertThat(issue.isDone).isFalse()
            release.countDown()
            login.get(10, TimeUnit.SECONDS)
            issue.get(10, TimeUnit.SECONDS)
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions", Long::class.java)).isEqualTo(2)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at IS NULL", Long::class.java)).isZero()
    }

    private fun issueTemporary(): String = accounts.issueTemporaryPassword(IssueTemporaryPasswordCommand(1, "test")).temporaryPassword

    private fun setPassword() {
        assertThat(initialPassword(SUPER, issueTemporary(), NEW_PASSWORD).response.status).isEqualTo(200)
        jdbc.execute("TRUNCATE admin_login_attempts")
    }

    private fun login(
        loginId: String,
        password: String,
        ip: String = "127.0.0.1",
    ): MvcResult =
        mvc
            .perform(
                post(LOGIN)
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .with { it.apply { remoteAddr = ip } }
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"loginId":"$loginId","password":"$password"}"""),
            ).andReturn()

    private fun initialPassword(
        loginId: String,
        temporary: String,
        newPassword: String,
    ): MvcResult =
        mvc
            .perform(
                post("/api/v1/admin/auth/initial-password")
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"loginId":"$loginId","temporaryPassword":"$temporary","newPassword":"$newPassword"}"""),
            ).andReturn()

    private fun code(result: MvcResult): String = JsonPath.read(result.response.contentAsString, "$.code")

    private fun bodyWithoutTrace(result: MvcResult): String =
        (ObjectMapper().readTree(result.response.contentAsString) as ObjectNode).apply { remove("traceId") }.toString()

    private companion object {
        const val LOGIN = "/api/v1/admin/auth/login"
    }
}
