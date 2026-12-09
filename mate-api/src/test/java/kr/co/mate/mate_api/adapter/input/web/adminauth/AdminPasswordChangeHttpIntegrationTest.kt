package kr.co.mate.mate_api.adapter.input.web.adminauth

import com.jayway.jsonpath.JsonPath
import jakarta.servlet.http.Cookie
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminaccount.AdminAccountUseCase
import kr.co.mate.mate_api.application.port.input.adminaccount.IssueTemporaryPasswordCommand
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
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put

private const val ORIGIN = "http://localhost:5173"
private const val SUPER = "super@example.invalid"
private const val FIRST = "correct-horse-battery"
private const val SECOND = "another-horse-staple"

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-password-synthetic-internal",
        "mate.internal-api.token-required=true",
        "mate.auth.admin.admin-origin=$ORIGIN",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminPasswordChangeHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var accounts: AdminAccountUseCase

    @BeforeEach
    fun prepare() {
        jdbc.execute(
            "TRUNCATE admin_login_attempts, admin_sessions, admin_account_credentials, admin_account_events, admin_accounts RESTART IDENTITY",
        )
        jdbc.update(
            "INSERT INTO admin_accounts (email, role, status, created_by, created_at, updated_at) VALUES (?, 'SUPER_ADMIN', 'ACTIVE', 'test', now(), now())",
            SUPER,
        )
        val temporary = accounts.issueTemporaryPassword(IssueTemporaryPasswordCommand(1, "test")).temporaryPassword
        val body = """{"loginId":"$SUPER","temporaryPassword":"$temporary","newPassword":"$FIRST"}"""
        val result =
            mvc
                .perform(
                    post(
                        "/api/v1/admin/auth/initial-password",
                    ).header(HttpHeaders.ORIGIN, ORIGIN).contentType(MediaType.APPLICATION_JSON).content(body),
                ).andReturn()
        assertThat(result.response.status).isEqualTo(200)
    }

    @Test
    fun changingThePasswordKeepsThisBrowserAndEndsEveryOtherSession() {
        val k1 = login(FIRST)
        val k2 = login(FIRST)

        val wrong = change(k1, "wrong-password-1", SECOND)
        assertThat(wrong.response.status).isEqualTo(400)
        assertThat(code(wrong)).isEqualTo("ADMIN_CURRENT_PASSWORD_MISMATCH")

        val changed = change(k1, FIRST, SECOND)
        assertThat(changed.response.status).isEqualTo(200)
        assertThat(JsonPath.read<Boolean>(changed.response.contentAsString, "$.data.changed")).isTrue()
        val k3 = cookie(changed)

        assertThat(me(k1)).isEqualTo(401)
        assertThat(me(k2)).isEqualTo(401)
        assertThat(me(k3)).isEqualTo(200)
        assertThat(loginStatus(FIRST)).isEqualTo(401)
        assertThat(loginStatus(SECOND)).isEqualTo(200)
        assertThat(jdbc.queryForList("SELECT action FROM admin_account_events ORDER BY id", String::class.java))
            .containsExactly("TEMPORARY_PASSWORD_ISSUED", "PASSWORD_CHANGED", "PASSWORD_CHANGED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at IS NULL", Long::class.java)).isEqualTo(2)
    }

    @Test
    fun changeNeedsTheAdminOriginAndAnAdminSession() {
        val k1 = login(FIRST)
        val body = """{"currentPassword":"$FIRST","newPassword":"$SECOND"}"""

        val noOrigin = mvc.perform(put(PASSWORD).cookie(k1).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn()
        assertThat(noOrigin.response.status).isEqualTo(403)
        assertThat(code(noOrigin)).isEqualTo("INVALID_REQUEST_ORIGIN")
        val internal =
            mvc
                .perform(
                    put(PASSWORD)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer admin-password-synthetic-internal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body),
                ).andReturn()
        assertThat(internal.response.status).isEqualTo(403)
        assertThat(loginStatus(FIRST)).isEqualTo(200)
    }

    @Test
    fun fiveWrongCurrentPasswordsLockLoginToo() {
        val k1 = login(FIRST)

        val statuses = List(5) { change(k1, "wrong-password-$it", SECOND).response.status }
        val locked = change(k1, FIRST, SECOND)

        assertThat(statuses).containsOnly(400)
        assertThat(locked.response.status).isEqualTo(429)
        assertThat(locked.response.getHeader(HttpHeaders.RETRY_AFTER)!!.toLong()).isBetween(1L, 900L)
        assertThat(loginStatus(FIRST)).isEqualTo(401)
    }

    private fun change(
        session: Cookie,
        current: String,
        next: String,
    ): MvcResult =
        mvc
            .perform(
                put(PASSWORD)
                    .cookie(session)
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"currentPassword":"$current","newPassword":"$next"}"""),
            ).andReturn()

    private fun loginResult(password: String): MvcResult =
        mvc
            .perform(
                post("/api/v1/admin/auth/login")
                    .header(HttpHeaders.ORIGIN, ORIGIN)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"loginId":"$SUPER","password":"$password"}"""),
            ).andReturn()

    private fun login(password: String): Cookie = cookie(loginResult(password).also { assertThat(it.response.status).isEqualTo(200) })

    private fun loginStatus(password: String): Int = loginResult(password).response.status

    private fun me(session: Cookie): Int =
        mvc
            .perform(get("/api/v1/admin/me").cookie(session))
            .andReturn()
            .response.status

    private fun cookie(result: MvcResult): Cookie =
        Cookie(
            "mate_admin_session",
            result.response
                .getHeader(HttpHeaders.SET_COOKIE)!!
                .substringAfter("=")
                .substringBefore(";"),
        )

    private fun code(result: MvcResult): String = JsonPath.read(result.response.contentAsString, "$.code")

    private companion object {
        const val PASSWORD = "/api/v1/admin/me/password"
    }
}
