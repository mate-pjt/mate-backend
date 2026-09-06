package kr.co.mate.mate_api.adapter.input.web.biddeadlinereminder

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationCommand
import kr.co.mate.mate_api.application.port.input.auth.AccessAuthenticationUseCase
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

@SpringBootTest(
    properties = [
        "mate.bid-deadline-reminder.scheduler-enabled=false",
        "mate.internal-api.ingestion-token=mat176-internal-test",
        "mate.internal-api.token-required=true",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class BidDeadlineReminderRuleHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var mapper: JsonMapper

    @MockitoBean private lateinit var authentication: AccessAuthenticationUseCase
    private val path = "/api/v1/admin/bid-notice-deadline-reminder-rules"
    private val internal = "Bearer mat176-internal-test"

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE accounts, bid_deadline_reminder_rules RESTART IDENTITY CASCADE")
        jdbc.execute("INSERT INTO accounts(id,email,status) VALUES (176,'http-test@example.com','ACTIVE')")
        doAnswer { invocation ->
            val command = invocation.getArgument<AccessAuthenticationCommand>(0)
            check(command.accessToken == "mat176-valid-user")
            AccountPrincipal(176, UUID.fromString("00000000-0000-0000-0000-000000000176"))
        }.`when`(authentication).authenticate(anyAccessCommand())
    }

    @Test
    fun authorization_validUserPositiveControl_allAdminMethodsRejectWithoutMutation() {
        mvc
            .perform(get("/api/v1/me/notifications/unread-count").header("Authorization", "Bearer mat176-valid-user"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.unreadCount").value(0))
        val id = create(1, "DAY")
        val before = jdbc.queryForList("SELECT * FROM bid_deadline_reminder_rules")
        val requests =
            listOf(
                get(path),
                post(path).contentType("application/json").content("""{"value":5,"unit":"HOUR"}"""),
                put("$path/$id").contentType("application/json").content("""{"value":5,"unit":"HOUR","expectedRevision":1}"""),
                delete("$path/$id").queryParam("expectedRevision", "1"),
            )
        for (request in requests) {
            mvc
                .perform(request.header("Authorization", "Bearer mat176-valid-user"))
                .andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.isSuccess").value(false))
        }
        mvc.perform(get(path)).andExpect(status().isUnauthorized)
        assertThat(jdbc.queryForList("SELECT * FROM bid_deadline_reminder_rules")).isEqualTo(before)
    }

    @Test
    fun crud_internalIdentity_returnsSortedCommonResponsesAndPreciseErrors() {
        create(10, "MINUTE")
        val day = create(1, "DAY")
        mvc
            .perform(get(path).header("Authorization", internal))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data[0].offsetMinutes").value(1440))
            .andExpect(jsonPath("$.data[1].offsetMinutes").value(10))
        mvc
            .perform(post(path).header("Authorization", internal).contentType("application/json").content("""{"value":24,"unit":"HOUR"}"""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("BDR003"))
        mvc
            .perform(
                put(
                    "$path/$day",
                ).header(
                    "Authorization",
                    internal,
                ).contentType("application/json")
                    .content("""{"value":24,"unit":"HOUR","expectedRevision":1}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.revision").value(2))
            .andExpect(jsonPath("$.data.id").value(day))
        mvc
            .perform(delete("$path/$day").header("Authorization", internal).queryParam("expectedRevision", "1"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("BDR004"))
        mvc
            .perform(delete("$path/$day").header("Authorization", internal).queryParam("expectedRevision", "2"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data").doesNotExist())
        mvc
            .perform(delete("$path/$day").header("Authorization", internal).queryParam("expectedRevision", "1"))
            .andExpect(status().isOk)
        mvc
            .perform(
                put(
                    "$path/$day",
                ).header(
                    "Authorization",
                    internal,
                ).contentType("application/json")
                    .content("""{"value":1,"unit":"DAY","expectedRevision":2}"""),
            ).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("BDR002"))
        mvc
            .perform(delete("$path/9999").header("Authorization", internal).queryParam("expectedRevision", "1"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("BDR002"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "{}", "{\"value\":1}", "{\"unit\":\"DAY\"}", "{\"value\":null,\"unit\":\"DAY\"}",
            "{\"value\":1.5,\"unit\":\"DAY\"}", "{\"value\":\"1\",\"unit\":\"DAY\"}",
            "{\"value\":1,\"unit\":0}", "{\"value\":1,\"unit\":\"WEEK\"}", "{\"value\":9223372036854775808,\"unit\":\"DAY\"}",
        ],
    )
    fun create_invalidJson_returnsCommonBindingErrorWithoutWrites(body: String) {
        mvc
            .perform(post(path).header("Authorization", internal).contentType("application/json").content(body))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.isSuccess").value(false))
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bid_deadline_reminder_rules", Int::class.java)).isZero()
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "-1", "2147483648", "9223372036854775807", "1491309"])
    fun create_integerOrConversionOverflow_returnsBusinessError(value: String) {
        mvc
            .perform(
                post(path).header("Authorization", internal).contentType("application/json").content("""{"value":$value,"unit":"DAY"}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("BDR001"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["null", "0", "-1", "1.5", "\"1\"", "9223372036854775808"])
    fun update_invalidRevision_returnsCommonError(revision: String) {
        val id = create(10, "MINUTE")
        mvc
            .perform(
                put(
                    "$path/$id",
                ).header(
                    "Authorization",
                    internal,
                ).contentType("application/json")
                    .content("""{"value":20,"unit":"MINUTE","expectedRevision":$revision}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        assertThat(jdbc.queryForObject("SELECT revision FROM bid_deadline_reminder_rules WHERE id=?", Long::class.java, id)).isEqualTo(1)
    }

    @Test
    fun mutation_missingRevisionAndNonpositiveId_returnsCommonError() {
        mvc
            .perform(
                put("$path/1").header("Authorization", internal).contentType("application/json").content("""{"value":1,"unit":"DAY"}"""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        mvc
            .perform(
                delete("$path/1").header("Authorization", internal),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        mvc
            .perform(delete("$path/0").header("Authorization", internal).queryParam("expectedRevision", "1"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
    }

    private fun create(
        value: Int,
        unit: String,
    ): Long {
        val response =
            mvc
                .perform(
                    post(
                        path,
                    ).header("Authorization", internal).contentType("application/json").content("""{"value":$value,"unit":"$unit"}"""),
                ).andExpect(
                    status().isCreated,
                ).andExpect(jsonPath("$.isSuccess").value(true))
                .andExpect(jsonPath("$.data.revision").value(1))
                .andReturn()
        return mapper
            .readTree(response.response.contentAsString)
            .path("data")
            .path("id")
            .longValue()
    }

    private fun anyAccessCommand(): AccessAuthenticationCommand {
        any<AccessAuthenticationCommand>()
        return AccessAuthenticationCommand("placeholder")
    }
}
