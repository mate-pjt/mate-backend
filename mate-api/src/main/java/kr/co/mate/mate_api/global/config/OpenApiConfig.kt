package kr.co.mate.mate_api.global.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OperationCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.method.HandlerMethod

@Configuration
class OpenApiConfig {
    @Bean
    fun mateOpenApi(): OpenAPI =
        OpenAPI()
            .info(
                Info()
                    .title("Mate API")
                    .version("v1")
                    .description("Mate backend API 문서"),
            ).components(
                Components()
                    .addSecuritySchemes(
                        BEARER_AUTH,
                        SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .bearerFormat("internal-token"),
                    ),
            )

    @Bean
    fun commonOperationCustomizer(): OperationCustomizer =
        OperationCustomizer { operation, handlerMethod ->
            operation
                .addCommonErrorResponses()
                .applyInternalApiSecurity(handlerMethod)
        }

    private fun Operation.addCommonErrorResponses(): Operation {
        responses.addApiResponse("400", ApiResponse().description("요청 형식 또는 필드 검증 실패"))
        responses.addApiResponse("500", ApiResponse().description("서버 내부 오류"))

        return this
    }

    private fun Operation.applyInternalApiSecurity(handlerMethod: HandlerMethod): Operation {
        if (!handlerMethod.isInternalApi()) {
            return this
        }

        responses.addApiResponse("401", ApiResponse().description("내부 API 인증 실패"))
        responses.addApiResponse("403", ApiResponse().description("내부 API 접근 권한 없음"))
        addSecurityItem(SecurityRequirement().addList(BEARER_AUTH))

        return this
    }

    private fun HandlerMethod.isInternalApi(): Boolean =
        beanType
            .requestMappingPaths()
            .any { it.startsWith("/internal") }

    private fun Class<*>.requestMappingPaths(): List<String> =
        AnnotatedElementUtils
            .findMergedAnnotation(this, RequestMapping::class.java)
            ?.path
            ?.toList()
            .orEmpty()
            .ifEmpty {
                AnnotatedElementUtils
                    .findMergedAnnotation(this, RequestMapping::class.java)
                    ?.value
                    ?.toList()
                    .orEmpty()
            }

    private companion object {
        private const val BEARER_AUTH = "bearerAuth"
    }
}
