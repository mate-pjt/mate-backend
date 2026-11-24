package kr.co.mate.mate_api.adapter.input.web.docs

import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.security.HealthSecurityTestConfiguration
import kr.co.mate.mate_api.global.security.UserApiSecurityConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(AppReferenceController::class)
@AutoConfigureMockMvc
@Import(
    SecurityConfig::class,
    UserApiSecurityConfiguration::class,
    HealthSecurityTestConfiguration::class,
    ReferenceTestConfiguration::class,
)
@TestPropertySource(properties = ["mate.internal-api.ingestion-token=synthetic-test", "mate.internal-api.token-required=true"])
class AppReferenceSecurityTest {
    @Autowired
    private lateinit var mvc: MockMvc

    @Autowired
    private lateinit var controller: AppReferenceController

    @Test
    fun realSecurityChainKeepsTheTwoDocumentsSeparate() {
        val public =
            mapOf(
                "/swagger-ui/app-reference.html" to controller.reference(),
                "/v3/api-docs" to controller.contract(),
            )
        for ((route, response) in public) {
            mvc.perform(get(route)).andExpect(status().isOk).andExpect(content().string(response.body!!))
            mvc.perform(get(route).with(user("reader").roles("USER"))).andExpect(status().isOk).andExpect(content().string(response.body!!))
            mvc.perform(get(route).header("Authorization", "Bearer synthetic-test")).andExpect(status().isOk)
        }
        val restricted =
            mapOf(
                "/api/v1/admin/swagger/index.html" to controller.adminReference(),
                "/api/v1/admin/swagger/openapi.json" to controller.adminContract(),
            )
        for ((route, response) in restricted) {
            mvc.perform(get(route)).andExpect(status().isUnauthorized)
            mvc.perform(get(route).with(user("reader").roles("USER"))).andExpect(status().isUnauthorized)
            mvc.perform(get(route).header("Authorization", "Bearer synthetic-user")).andExpect(status().isUnauthorized)
            mvc
                .perform(get(route).header("Authorization", "Bearer synthetic-test"))
                .andExpect(status().isOk)
                .andExpect(content().string(response.body!!))
        }
    }
}

/** dev의 외부 설정을 불러오지 않고 실제 컨트롤러와 기존 보안 필터를 조립한다. */
@TestConfiguration
class ReferenceTestConfiguration {
    @Bean
    fun referenceForSecurityTest(properties: InternalApiProperties): AppReferenceController = AppReferenceController(properties)
}
