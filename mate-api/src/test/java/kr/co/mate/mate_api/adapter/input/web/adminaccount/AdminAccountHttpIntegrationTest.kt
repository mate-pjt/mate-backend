package kr.co.mate.mate_api.adapter.input.web.adminaccount

import com.jayway.jsonpath.JsonPath
import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.out.adminaccount.AdminAccountPort
import kr.co.mate.mate_api.application.port.out.adminauth.AdminSessionPort
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountAction
import kr.co.mate.mate_api.domain.adminaccount.AdminAccountStatus
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val LAST_SUPER_ADMIN = "ADMIN_ACCOUNT_LAST_SUPER_ADMIN"

@SpringBootTest(
    properties = [
        "mate.internal-api.ingestion-token=admin-account-synthetic-internal",
        "mate.internal-api.token-required=true",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminAccountHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var sessions: AdminSessionUseCase

    @Autowired private lateinit var passwordEncoder: PasswordEncoder

    @Autowired private lateinit var transactions: TransactionTemplate

    @Autowired private lateinit var accountPort: AdminAccountPort

    @Autowired private lateinit var sessionPort: AdminSessionPort

    private val base = "/api/v1/admin/admin-accounts"
    private val internal = "Bearer admin-account-synthetic-internal"

    @BeforeEach
    fun prepare() {
        jdbc.execute(
            "TRUNCATE admin_login_attempts, admin_sessions, admin_account_credentials, admin_account_events, admin_accounts RESTART IDENTITY",
        )
    }

    @Test
    fun internalTokenCreatesListsAndChangesAccountsWithAuditRows() {
        create("  Ops.Lead@Example.COM ", "SUPER_ADMIN")
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", "$base/1"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.email").value("ops.lead@example.com"))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.createdBy").value("internal-api"))
        create("operator@example.com", "OPERATOR").andExpect(status().isCreated)

        change(2, """{"role":"SUPER_ADMIN","status":"DISABLED"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.role").value("SUPER_ADMIN"))
            .andExpect(jsonPath("$.data.status").value("DISABLED"))
        change(2, """{"status":"DISABLED"}""").andExpect(status().isOk)
        mvc
            .perform(get(base).header("Authorization", internal))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.items.length()").value(2))
            .andExpect(jsonPath("$.data.items[0].id").value(1))
            .andExpect(jsonPath("$.data.items[1].status").value("DISABLED"))

        assertThat(events()).containsExactly(
            "1 CREATED SUPER_ADMIN ACTIVE internal-api",
            "2 CREATED OPERATOR ACTIVE internal-api",
            "2 ROLE_CHANGED SUPER_ADMIN DISABLED internal-api",
            "2 STATUS_CHANGED SUPER_ADMIN DISABLED internal-api",
        )
    }

    @Test
    fun requestsWithoutInternalTokenAreRejected() {
        mvc.perform(get(base)).andExpect(status().isUnauthorized)
        mvc
            .perform(post(base).contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@example.com","role":"SUPER_ADMIN"}"""))
            .andExpect(status().isUnauthorized)
        mvc
            .perform(patch("$base/1").contentType(MediaType.APPLICATION_JSON).content("""{"role":"OPERATOR"}"""))
            .andExpect(status().isUnauthorized)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_accounts", Long::class.java)).isZero()
    }

    @Test
    fun invalidInputsAndDuplicatesUseContractErrorCodes() {
        create("a@example.com", "OPERATOR").andExpect(status().isCreated)

        create("A@EXAMPLE.COM", "SUPER_ADMIN")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("ADMIN_ACCOUNT_EMAIL_DUPLICATED"))
        create("not-an-email", "OPERATOR").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("C001"))
        create("b@example.com", "OWNER").andExpect(status().isBadRequest)
        change(1, "{}").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("C001"))
        change(99, """{"role":"OPERATOR"}""").andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("ADMIN_ACCOUNT_NOT_FOUND"))
        assertThat(events()).hasSize(1)
    }

    @Test
    fun lastActiveSuperAdminCannotBeDemotedOrDisabledUntilASecondExists() {
        create("first@example.com", "SUPER_ADMIN").andExpect(status().isCreated)

        change(1, """{"role":"OPERATOR"}""").andExpect(status().isConflict).andExpect(jsonPath("$.code").value(LAST_SUPER_ADMIN))
        change(1, """{"status":"DISABLED"}""").andExpect(status().isConflict).andExpect(jsonPath("$.code").value(LAST_SUPER_ADMIN))
        create("second@example.com", "SUPER_ADMIN").andExpect(status().isCreated)
        change(1, """{"role":"OPERATOR"}""").andExpect(status().isOk)

        change(2, """{"status":"DISABLED"}""").andExpect(status().isConflict)
        assertThat(events()).containsExactly(
            "1 CREATED SUPER_ADMIN ACTIVE internal-api",
            "2 CREATED SUPER_ADMIN ACTIVE internal-api",
            "1 ROLE_CHANGED OPERATOR ACTIVE internal-api",
        )
    }

    @Test
    fun simultaneousDisableOfTheLastTwoSuperAdminsKeepsOneActive() {
        create("first@example.com", "SUPER_ADMIN").andExpect(status().isCreated)
        create("second@example.com", "SUPER_ADMIN").andExpect(status().isCreated)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val statuses =
            Executors.newFixedThreadPool(2).use { executor ->
                val requests =
                    listOf(1L, 2L).map { id ->
                        executor.submit<Int> {
                            ready.countDown()
                            check(start.await(10, TimeUnit.SECONDS))
                            change(id, """{"status":"DISABLED"}""").andReturn().response.status
                        }
                    }
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
                start.countDown()
                requests.map { it.get(30, TimeUnit.SECONDS) }
            }

        assertThat(statuses).containsExactlyInAnyOrder(200, 409)
        assertThat(
            jdbc.queryForObject("SELECT count(*) FROM admin_accounts WHERE role = 'SUPER_ADMIN' AND status = 'ACTIVE'", Long::class.java),
        ).isEqualTo(1)
    }

    @Test
    fun temporaryPasswordIsShownOnceStoredAsHashAndEndsOpenSessions() {
        create("super@example.invalid", "SUPER_ADMIN").andExpect(status().isCreated)
        sessions.issue("super@example.invalid")
        jdbc.update(
            """
            INSERT INTO admin_account_credentials
                (admin_account_id, password_hash, password_kind, failed_attempt_count, locked_until, password_changed_at, updated_at)
            VALUES (1, 'old-hash', 'PERMANENT', 5, now() + interval '15 minutes', now(), now())
            """.trimIndent(),
        )

        val first = issue(1).andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")).andReturn()
        val password = JsonPath.read<String>(first.response.contentAsString, "$.data.temporaryPassword")
        val second =
            JsonPath.read<String>(
                issue(1)
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString,
                "$.data.temporaryPassword",
            )

        assertThat(password).matches("[A-HJ-NP-Za-km-z2-9]{16}")
        assertThat(second).isNotEqualTo(password)
        val row =
            jdbc.queryForMap(
                """
                SELECT password_hash, password_kind, failed_attempt_count, locked_until,
                       EXTRACT(EPOCH FROM temporary_expires_at - password_changed_at)::bigint AS validity_seconds
                FROM admin_account_credentials WHERE admin_account_id = 1
                """.trimIndent(),
            )
        val hash = row["password_hash"] as String
        assertThat(hash).startsWith("$2").doesNotContain(second)
        assertThat(passwordEncoder.matches(second, hash)).isTrue()
        assertThat(passwordEncoder.matches(password, hash)).isFalse()
        assertThat(row["password_kind"]).isEqualTo("TEMPORARY")
        assertThat(row["failed_attempt_count"]).isEqualTo(0)
        assertThat(row["locked_until"]).isNull()
        assertThat(row["validity_seconds"]).isEqualTo(86_400L)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at IS NULL", Long::class.java)).isZero()
        assertThat(events()).containsExactly(
            "1 CREATED SUPER_ADMIN ACTIVE internal-api",
            "1 TEMPORARY_PASSWORD_ISSUED SUPER_ADMIN ACTIVE internal-api",
            "1 TEMPORARY_PASSWORD_ISSUED SUPER_ADMIN ACTIVE internal-api",
        )
        issue(99).andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("ADMIN_ACCOUNT_NOT_FOUND"))
        mvc.perform(post("$base/1/temporary-password")).andExpect(status().isUnauthorized)
    }

    @Test
    fun issuingWhileTheSameAccountIsBeingDisabledWaitsAndRecordsTheDisabledState() {
        create("super@example.invalid", "SUPER_ADMIN").andExpect(status().isCreated)
        create("op@example.invalid", "OPERATOR").andExpect(status().isCreated)
        issue(2).andExpect(status().isOk)
        sessions.issue("op@example.invalid")
        val locked = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            // 사용 중지 거래와 같은 순서: 계정 행 FOR UPDATE → (잠시 뒤) 상태 변경 → 그 계정 세션 끝내기 → 이력
            val disable =
                executor.submit {
                    transactions.executeWithoutResult {
                        accountPort.lockWithActiveSuperAdmins(2)
                        locked.countDown()
                        Thread.sleep(1_500)
                        val now = OffsetDateTime.now()
                        val disabled = accountPort.update(2, AdminRole.OPERATOR, AdminAccountStatus.DISABLED, now)
                        sessionPort.revokeAllForAccount(2, now)
                        accountPort.appendEvent(disabled, AdminAccountAction.STATUS_CHANGED, "internal-api", now)
                    }
                }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()
            val reissue = executor.submit<Int> { issue(2).andReturn().response.status }
            disable.get(20, TimeUnit.SECONDS)
            assertThat(reissue.get(20, TimeUnit.SECONDS)).isEqualTo(200)
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at IS NULL", Long::class.java)).isZero()
        // 발급은 사용 중지가 끝나기를 기다렸다가 읽으므로, 이력에 바뀐 뒤 상태(DISABLED)가 남는다.
        assertThat(events().takeLast(2)).containsExactly(
            "2 STATUS_CHANGED OPERATOR DISABLED internal-api",
            "2 TEMPORARY_PASSWORD_ISSUED OPERATOR DISABLED internal-api",
        )
    }

    @Test
    fun aSessionSavedWhileIssuingWaitsForThePasswordRowIsAlsoEnded() {
        create("op@example.invalid", "OPERATOR").andExpect(status().isCreated)
        issue(1).andExpect(status().isOk)
        val locked = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            // 로그인과 같은 순서: 비밀번호 행 FOR UPDATE → (발급이 시각을 읽고 이 행을 기다리는 사이) 세션 저장
            val login =
                executor.submit {
                    transactions.executeWithoutResult {
                        jdbc.queryForList("SELECT admin_account_id FROM admin_account_credentials WHERE admin_account_id = 1 FOR UPDATE")
                        locked.countDown()
                        Thread.sleep(1_500)
                        sessions.issue("op@example.invalid")
                    }
                }
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue()
            val reissue = executor.submit<Int> { issue(1).andReturn().response.status }
            login.get(20, TimeUnit.SECONDS)
            assertThat(reissue.get(20, TimeUnit.SECONDS)).isEqualTo(200)
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at IS NULL", Long::class.java)).isZero()
        assertThat(jdbc.queryForObject("SELECT count(*) FROM admin_sessions WHERE revoked_at < created_at", Long::class.java)).isZero()
    }

    private fun issue(id: Long): ResultActions = mvc.perform(post("$base/$id/temporary-password").header("Authorization", internal))

    private fun create(
        email: String,
        role: String,
    ): ResultActions =
        mvc.perform(
            post(base).header("Authorization", internal).contentType(MediaType.APPLICATION_JSON).content(
                """{"email":"$email","role":"$role"}""",
            ),
        )

    private fun change(
        id: Long,
        body: String,
    ): ResultActions =
        mvc.perform(patch("$base/$id").header("Authorization", internal).contentType(MediaType.APPLICATION_JSON).content(body))

    private fun events(): List<String> =
        jdbc.queryForList(
            """
            SELECT admin_account_id || ' ' || action || ' ' || role || ' ' || status || ' ' || actor_principal
            FROM admin_account_events ORDER BY id
            """.trimIndent(),
            String::class.java,
        )
}
