package kr.co.mate.mate_api.adapter.input.web.docs

import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import tools.jackson.databind.ObjectMapper

class AppReferenceControllerTest {
    private val context =
        ApplicationContextRunner()
            .withBean(InternalApiProperties::class.java, { InternalApiProperties() })
            .withUserConfiguration(AppReferenceController::class.java)

    @Test
    fun servesOnlyAppOperationsFromThePublicDocument() {
        context.withPropertyValues("spring.profiles.active=dev").run { app ->
            val docs = app.getBean(AppReferenceController::class.java)
            verify(docs.contract().body!!, docs.reference().body!!, 162, false)
            assertThat(docs.adminReference().statusCode.value()).isEqualTo(404)
            assertThat(docs.adminContract().statusCode.value()).isEqualTo(404)
        }
    }

    @Test
    fun administratorDocumentHasOnlyAdministrativeOperations() {
        val docs = AppReferenceController(InternalApiProperties(ingestionToken = "synthetic-test"))
        verify(docs.adminContract().body!!, docs.adminReference().body!!, 57, true)
    }

    private fun verify(
        json: String,
        html: String,
        count: Int,
        admin: Boolean,
    ) {
        val spec = ObjectMapper().readTree(json)
        val paths = spec.path("paths")
        assertThat(paths.properties().sumOf { it.value.size() }).isEqualTo(count)
        if (!admin) {
            assertThat(paths.path("/api/v1/me/withdrawal").has("post")).isTrue()
            assertThat(paths.path("/api/v1/account-business-connections/{connectionId}").has("delete")).isTrue()
            assertThat(paths.path("/api/v1/feedback").has("post")).isTrue()
        }
        for (path in paths.propertyNames()) {
            assertThat(path.startsWith("/api/v1/")).isTrue()
            assertThat(path.startsWith("/api/v1/admin/")).isEqualTo(admin)
        }
        val embedded = html.substringAfter("<script id=\"app-spec\" type=\"application/json\">").substringBefore("</script>")
        assertThat(ObjectMapper().readTree(embedded)).isEqualTo(spec)
        val guides = html.substringAfter("<script id=\"page-guides\" type=\"application/json\">").substringBefore("</script>")
        val guideRows = ObjectMapper().readTree(guides).path("rows")
        assertThat(guideRows.size()).isEqualTo(if (admin) 0 else 31)
        for (guide in guideRows) {
            for (stage in guide.path("stages")) {
                for (call in stage.path("calls")) {
                    val method = call.path(0).asText()
                    val path = call.path(1).asText()
                    assertThat(paths.path(path).has(method)).isTrue()
                }
            }
        }
        assertThat(html).contains("connect-src 'none'", "id=\"sidebar\"", "API 레퍼런스", "응답 예시")
        assertThat(html).doesNotContain("@@SPEC@@", "@@GUIDES@@", "SwaggerUIBundle", "Try it out", "fetch(")
    }

    @Test
    fun requiresDevelopmentProfileAndBothDocumentationSwitches() {
        for (profile in listOf("prod", "test", "dev,prod")) {
            context.withPropertyValues("spring.profiles.active=$profile").run { app ->
                assertThat(app).doesNotHaveBean(AppReferenceController::class.java)
            }
        }
        for (setting in listOf("swagger-ui.enabled", "api-docs.enabled")) {
            context.withPropertyValues("spring.profiles.active=dev", "springdoc.$setting=false").run { app ->
                assertThat(app).doesNotHaveBean(AppReferenceController::class.java)
            }
        }
    }
}
