package kr.co.mate.mate_api.adapter.input.web.docs

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import java.security.MessageDigest
import java.util.HexFormat

class AppReferenceControllerTest {
    private val context = ApplicationContextRunner().withUserConfiguration(AppReferenceController::class.java)

    @Test
    fun servesCertifiedDocumentOnTestServer() {
        context.withPropertyValues("spring.profiles.active=dev").run { app ->
            val response = app.getBean(AppReferenceController::class.java).reference()
            val bytes = requireNotNull(response.body).inputStream.use { it.readAllBytes() }
            val hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
            assertThat(hash).isEqualTo("55359a385115b28bfcff538ff057ffec7dc3db3f1995afe80e01c01e5e1f0a93")
        }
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
