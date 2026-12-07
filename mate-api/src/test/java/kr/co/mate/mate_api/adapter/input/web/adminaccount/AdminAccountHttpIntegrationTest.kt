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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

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
        jdbc.execute("TRUNCATE admin_account_events, admin_accounts RESTART IDENTITY")
    }

    @Test
    fun internalTokenCreatesAndListsAccountsWithAuditRows() {
        create("  Ops.Lead@Example.COM ", "SUPER_ADMIN")
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", "$base/1"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.email").value("ops.lead@example.com"))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.createdBy").value("internal-api"))
        create("operator@example.com", "OPERATOR").andExpect(status().isCreated)

        mvc
            .perform(get(base).header("Authorization", internal))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.items.length()").value(2))
            .andExpect(jsonPath("$.data.items[0].id").value(1))
            .andExpect(jsonPath("$.data.items[1].role").value("OPERATOR"))

        assertThat(events()).containsExactly(
            "1 CREATED SUPER_ADMIN ACTIVE internal-api",
            "2 CREATED OPERATOR ACTIVE internal-api",
        )
    }

    @Test
    fun requestsWithoutInternalTokenAreRejected() {
        mvc.perform(get(base)).andExpect(status().isUnauthorized)
        mvc
            .perform(post(base).contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@example.com","role":"SUPER_ADMIN"}"""))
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
        assertThat(events()).hasSize(1)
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

    private fun events(): List<String> =
        jdbc.queryForList(
            """
            SELECT admin_account_id || ' ' || action || ' ' || role || ' ' || status || ' ' || actor_principal
            FROM admin_account_events ORDER BY id
            """.trimIndent(),
            String::class.java,
        )
}
