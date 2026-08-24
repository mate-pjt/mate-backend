package kr.co.mate.mate_api.global.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import kr.co.mate.mate_api.adapter.input.web.auth.BrowserSessionController
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.GoogleOAuthSessionCompletionController
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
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
                    ).addSecuritySchemes(
                        USER_ACCESS_JWT,
                        SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .bearerFormat("JWT"),
                    ).addSecuritySchemes(
                        REFRESH_COOKIE_AUTH,
                        SecurityScheme()
                            .type(SecurityScheme.Type.APIKEY)
                            .`in`(SecurityScheme.In.COOKIE)
                            .name("mate_refresh_token"),
                    ).addSecuritySchemes(
                        OAUTH_COMPLETION_COOKIE_AUTH,
                        SecurityScheme()
                            .type(SecurityScheme.Type.APIKEY)
                            .`in`(SecurityScheme.In.COOKIE)
                            .name("mate_oauth_session_completion"),
                    ),
            )

    @Bean
    fun commonOperationCustomizer(): OperationCustomizer =
        OperationCustomizer { operation, handlerMethod ->
            operation
                .addCommonErrorResponses()
                .applyAuthenticationSecurity(handlerMethod)
        }

    private fun Operation.addCommonErrorResponses(): Operation {
        responses.addApiResponse("400", ApiResponse().description("요청 형식 또는 필드 검증 실패"))
        responses.addApiResponse("500", ApiResponse().description("서버 내부 오류"))

        return this
    }

    private fun Operation.applyAuthenticationSecurity(handlerMethod: HandlerMethod): Operation {
        if (handlerMethod.isInternalOrAdminApi()) {
            responses.addApiResponse("401", ApiResponse().description("내부 API 인증 실패"))
            responses.addApiResponse("403", ApiResponse().description("내부 API 접근 권한 없음"))
            addSecurityItem(SecurityRequirement().addList(BEARER_AUTH))
            return this
        }

        if (handlerMethod.hasAccountPrincipal()) {
            responses.addApiResponse("401", ApiResponse().description("사용자 access token 인증 실패"))
            responses.addApiResponse("403", ApiResponse().description("회사 또는 기능 접근 권한 없음"))
            addSecurityItem(SecurityRequirement().addList(USER_ACCESS_JWT))
            return this
        }

        if (handlerMethod.beanType == BrowserSessionController::class.java) {
            when (handlerMethod.method.name) {
                "refresh" -> addSecurityItem(SecurityRequirement().addList(REFRESH_COOKIE_AUTH))
                "logout" -> {
                    addSecurityItem(SecurityRequirement())
                    addSecurityItem(SecurityRequirement().addList(REFRESH_COOKIE_AUTH))
                }
            }
            return this
        }

        if (handlerMethod.beanType == GoogleOAuthSessionCompletionController::class.java) {
            addSecurityItem(SecurityRequirement().addList(OAUTH_COMPLETION_COOKIE_AUTH))
            return this
        }

        return this
    }

    private fun HandlerMethod.isInternalOrAdminApi(): Boolean =
        beanType.requestMappingPaths().any { it.startsWith("/internal") || it.startsWith("/api/v1/admin") }

    private fun HandlerMethod.hasAccountPrincipal(): Boolean = methodParameters.any { it.parameterType == AccountPrincipal::class.java }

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
        private const val USER_ACCESS_JWT = "userAccessJwt"
        private const val REFRESH_COOKIE_AUTH = "refreshCookieAuth"
        private const val OAUTH_COMPLETION_COOKIE_AUTH = "oauthCompletionCookieAuth"
    }
}
