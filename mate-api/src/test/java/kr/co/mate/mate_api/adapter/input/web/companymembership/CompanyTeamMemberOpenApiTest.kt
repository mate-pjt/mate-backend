package kr.co.mate.mate_api.adapter.input.web.companymembership

import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=openapi-test-token", "mate.internal-api.token-required=true"])
class CompanyTeamMemberOpenApiTest {
    @Autowired private lateinit var mockMvc: MockMvc

    @Autowired private lateinit var objectMapper: ObjectMapper

    @Test
    fun `team schemas publish required nullable date and phone fields`() {
        fun strings(node: JsonNode) = (0 until node.size()).map { node.get(it).asText() }

        val response =
            mockMvc
                .perform(get("/v3/api-docs"))
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val document = objectMapper.readTree(response)
        val schemas = document.path("components").path("schemas")
        val member = schemas.path("CompanyTeamMemberResponse")
        val fields = member.path("properties")

        assertThat(document.path("paths").has("/api/v1/companies/{companyId}/members")).isTrue()
        assertThat(document.path("paths").has("/api/v1/companies/{companyId}/members/{membershipId}")).isTrue()
        assertThat(strings(member.path("required"))).contains("birthDate", "mobilePhone")
        assertThat(strings(fields.path("birthDate").path("type")).toSet()).isEqualTo(setOf("string", "null"))
        assertThat(fields.path("birthDate").path("format").asText()).isEqualTo("date")
        assertThat(strings(fields.path("mobilePhone").path("type")).toSet()).isEqualTo(setOf("string", "null"))
        val pageItems =
            schemas
                .path("CompanyTeamMemberPageResponse")
                .path("properties")
                .path("content")
                .path("items")
        assertThat(pageItems.path("\$ref").asText()).isEqualTo("#/components/schemas/CompanyTeamMemberResponse")
    }
}
