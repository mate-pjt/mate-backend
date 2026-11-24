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
            verify(docs.contract().body!!, docs.reference().body!!, 127, false)
            assertThat(docs.adminReference().statusCode.value()).isEqualTo(404)
            assertThat(docs.adminContract().statusCode.value()).isEqualTo(404)
        }
    }

    @Test
    fun administratorDocumentHasOnlyAdministrativeOperations() {
        val docs = AppReferenceController(InternalApiProperties(ingestionToken = "synthetic-test"))
        verify(docs.adminContract().body!!, docs.adminReference().body!!, 41, true)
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
        for (path in paths.propertyNames()) {
            assertThat(path.startsWith("/api/v1/")).isTrue()
            assertThat(path.startsWith("/api/v1/admin/")).isEqualTo(admin)
        }
        assertThat(html).contains(json, "connect-src 'none'", "supportedSubmitMethods:[]", "업무 메뉴와 전체 검색")
        assertThat(html).doesNotContain("@@SPEC@@", "@@SWAGGER_JS@@", "@@SWAGGER_CSS@@")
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
