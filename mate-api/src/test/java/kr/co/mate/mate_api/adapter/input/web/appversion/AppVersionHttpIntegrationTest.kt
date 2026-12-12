package kr.co.mate.mate_api.adapter.input.web.appversion

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** 관리자 저장부터 공개 조회까지 실제 보안·DB를 거쳐 확인한다. */
@SpringBootTest(properties = ["mate.internal-api.ingestion-token=app-version-test", "mate.internal-api.token-required=true"])
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AppVersionHttpIntegrationTest {
    @Autowired private lateinit var mvc: MockMvc

    @Autowired private lateinit var jdbc: JdbcTemplate

    private val adminPath = "/api/v1/admin/app-versions/web"
    private val publicPath = "/api/v1/app-versions/web"
    private val internal = "Bearer app-version-test"

    @BeforeEach
    fun reset() {
        jdbc.execute("TRUNCATE app_versions")
    }

    @Test
    fun `저장된 값이 없으면 로그인 없이 두 버전을 null로 조회한다`() {
        mvc
            .perform(get(publicPath))
            .andExpect(status().isOk)
            .andExpect(content().json("""{"isSuccess":true,"data":{"latestVersion":null,"minimumVersion":null}}"""))
    }

    @Test
    fun `관리자가 저장한 값이 공개 조회에 바로 보이고 null로 다시 비울 수 있다`() {
        mvc
            .perform(adminPut(body("1.2.0", "1.0.0")))
            .andExpect(status().isOk)
            .andExpect(content().json("""{"isSuccess":true,"data":{"latestVersion":"1.2.0","minimumVersion":"1.0.0"}}"""))
        mvc
            .perform(get(publicPath))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.latestVersion").value("1.2.0"))
            .andExpect(jsonPath("$.data.minimumVersion").value("1.0.0"))

        mvc
            .perform(adminPut(body("1.3", null)))
            .andExpect(status().isOk)
        mvc
            .perform(get(publicPath))
            .andExpect(content().json("""{"isSuccess":true,"data":{"latestVersion":"1.3","minimumVersion":null}}"""))
    }

    @Test
    fun `형식이 틀리거나 최소가 최신보다 높으면 400이고 기존 값을 그대로 둔다`() {
        mvc
            .perform(adminPut(body("1.2.0", "1.0.0")))
            .andExpect(status().isOk)
        val before = jdbc.queryForList("SELECT * FROM app_versions")

        val invalid =
            listOf(
                body("v1.3.0", "1.0.0") to "APV001",
                body("1.2.0", " 1.0") to "APV001",
                body("1.9.0", "1.10.0") to "APV002",
            )
        for ((request, code) in invalid) {
            mvc
                .perform(adminPut(request))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.isSuccess").value(false))
                .andExpect(jsonPath("$.code").value(code))
        }
        assertThat(jdbc.queryForList("SELECT * FROM app_versions")).isEqualTo(before)
    }

    @Test
    fun `내부 관리자 토큰이 없거나 다르면 401이고 아무것도 저장하지 않는다`() {
        for (authorization in listOf(null, "Bearer ordinary-user-token")) {
            val request = put(adminPath).contentType("application/json").content(body("9.9.9", null))
            authorization?.let { request.header("Authorization", it) }
            mvc
                .perform(request)
                .andExpect(status().isUnauthorized)
                .andExpect(jsonPath("$.isSuccess").value(false))
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM app_versions", Long::class.java)).isZero()
    }

    @Test
    fun `DB도 빠진 마디를 0으로 보고 최소가 최신보다 높은 값을 거절한다`() {
        val insert = "INSERT INTO app_versions(platform, latest_version, minimum_version, updated_at) VALUES ('WEB', ?, ?, now())"
        jdbc.update(insert, "1.10", "1.9.0")
        jdbc.execute("TRUNCATE app_versions")
        jdbc.update(insert, "1.2", "1.2.0")
        jdbc.execute("TRUNCATE app_versions")

        assertThatThrownBy { jdbc.update(insert, "1.9.0", "1.10") }
            .hasMessageContaining("app_versions_minimum_not_above_latest")
    }

    private fun adminPut(content: String) =
        put(adminPath)
            .header("Authorization", internal)
            .contentType("application/json")
            .content(content)

    private fun body(
        latest: String?,
        minimum: String?,
    ): String = """{"latestVersion":${latest?.let { "\"$it\"" }},"minimumVersion":${minimum?.let { "\"$it\"" }}}"""
}
