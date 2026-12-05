package kr.co.mate.mate_api.adapter.input.web.adminaccount

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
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

    private val base = "/api/v1/admin/admin-accounts"
    private val internal = "Bearer admin-account-synthetic-internal"

    @BeforeEach
    fun prepare() {
        jdbc.execute("TRUNCATE admin_sessions, admin_account_events, admin_accounts RESTART IDENTITY")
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
