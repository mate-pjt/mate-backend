package kr.co.mate.mate_api.global.config

import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.responses.ApiResponses
import kr.co.mate.mate_api.TestcontainersConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springdoc.core.customizers.OperationCustomizer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.method.HandlerMethod

@SpringBootTest
@ActiveProfiles("local")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
@TestPropertySource(
    properties = [
        "mate.internal-api.ingestion-token=test-ingestion-token",
        "mate.internal-api.token-required=true",
    ],
)
class OpenApiConfigTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var operationCustomizer: OperationCustomizer

    @DisplayName("OpenAPI 문서는 공통 에러 응답과 internal API Bearer 보안 스키마를 포함한다")
    @Test
    fun apiDocs_internalApi_containsCommonResponsesAndBearerSecurity() {
        mockMvc
            .perform(get("/v3/api-docs"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.type").value("http"))
            .andExpect(jsonPath("$.components.securitySchemes.bearerAuth.scheme").value("bearer"))
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['400'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['401'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['403'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.responses['500'].description").exists())
            .andExpect(jsonPath("$.paths['/internal/v1/nara/source-payloads'].post.security[0].bearerAuth").exists())
            .andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['400'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['401'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['403'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.responses['500'].description",
                ).exists(),
            ).andExpect(
                jsonPath(
                    "$.paths['/internal/v1/nara/bid-notice-participation-regions/source-payloads'].post.security[0].bearerAuth",
                ).exists(),
            )
    }

    @DisplayName("OpenAPI customizer는 non-internal API에 Bearer 보안과 internal 오류 응답을 추가하지 않는다")
    @Test
    fun commonOperationCustomizer_nonInternalApi_doesNotAddInternalSecurity() {
        val operation = operationCustomizer.customize(Operation().responses(ApiResponses()), publicHandlerMethod())

        assertThat(operation.responses).containsKeys("400", "500")
        assertThat(operation.responses).doesNotContainKeys("401", "403")
        assertThat(operation.security).isNullOrEmpty()
    }

    private fun publicHandlerMethod(): HandlerMethod {
        val controller = PublicApiController()
        val method = PublicApiController::class.java.getDeclaredMethod("ping")

        return HandlerMethod(controller, method)
    }

    @RestController
    @RequestMapping("/api/public")
    private class PublicApiController {
        @GetMapping("/ping")
        fun ping(): String = "pong"
    }
}
