package kr.co.mate.mate_api.global.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.global.config.properties.InternalApiProperties
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import org.slf4j.MDC
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter
import java.nio.charset.StandardCharsets

/**
 * Airflow 같은 내부 시스템이 호출하는 internal API 요청의 Bearer token을 검사한다.
 *
 * 이 filter는 사용자 인증을 대체하지 않는다. 내부 API만 최소한으로 보호하고,
 * 통과한 요청에는 SecurityConfig의 권한 규칙이 인식할 수 있도록 ROLE_INTERNAL_API를 부여한다.
 */
class InternalApiTokenFilter(
    private val properties: InternalApiProperties,
) : OncePerRequestFilter() {
    /** 내부 API가 아니거나, 관리자 로그인·로그아웃 경로이거나, 관리자 세션 filter가 맡는 요청은 검사하지 않는다. */
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI
        val internalPath = path == INTERNAL_MAIL_HEALTH_PATH || INTERNAL_API_PATH_PREFIXES.any(path::startsWith)
        return !internalPath || path.startsWith(ADMIN_AUTH_PATH_PREFIX) || AdminSessionFilter.handles(request)
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val configuredToken = properties.ingestionToken.trim()
        val requiresConfiguredToken =
            request.requestURI == INTERNAL_MAIL_HEALTH_PATH || request.requestURI.isAdminAccountPath()

        // 외부 노출될 수 있는 mail health와 관리자 계정 관리는 optional local 내부 API와 달리 항상 실제 설정 token을 요구한다.
        if (!requiresConfiguredToken && configuredToken.isBlank() && !properties.tokenRequired) {
            authenticateInternalApi()
            filterChain.doFilter(request, response)
            return
        }

        // token이 설정된 환경에서는 정확한 Bearer token만 controller까지 통과시킨다.
        val requestToken = request.extractBearerToken()
        if (configuredToken.isNotBlank() && requestToken == configuredToken) {
            authenticateInternalApi()
            filterChain.doFilter(request, response)
            return
        }

        writeUnauthorizedResponse(response)
    }

    private fun authenticateInternalApi() {
        val context = SecurityContextHolder.createEmptyContext()
        context.authentication =
            UsernamePasswordAuthenticationToken(
                INTERNAL_API_PRINCIPAL,
                null,
                listOf(SimpleGrantedAuthority(INTERNAL_API_AUTHORITY)),
            )
        SecurityContextHolder.setContext(context)
    }

    private fun String.isAdminAccountPath(): Boolean = this == ADMIN_ACCOUNT_PATH || startsWith("$ADMIN_ACCOUNT_PATH/")

    private fun HttpServletRequest.extractBearerToken(): String? =
        getHeader(HttpHeaders.AUTHORIZATION)
            ?.takeIf { it.startsWith(BEARER_PREFIX) }
            ?.removePrefix(BEARER_PREFIX)
            ?.trim()
            ?.takeIf { it.isNotBlank() }

    private fun writeUnauthorizedResponse(response: HttpServletResponse) {
        val errorCode = GlobalErrorCode.UNAUTHORIZED

        // 인증 실패 응답에는 token 값이나 비교 결과를 포함하지 않는다.
        response.status = errorCode.httpStatus.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.characterEncoding = StandardCharsets.UTF_8.name()
        response.writer.write(errorCode.toCommonResponseJson(MDC.get("traceId")))
    }

    // Security filter 단계에서는 MVC 응답 변환을 타지 않으므로 CommonResponse JSON 모양을 직접 맞춘다.
    private fun GlobalErrorCode.toCommonResponseJson(traceId: String?): String {
        val traceIdField = traceId?.let { ""","traceId":"${it.escapeJson()}"""" } ?: ""

        return """{"isSuccess":false,"code":"$code","message":"${message.escapeJson()}"$traceIdField}"""
    }

    private fun String.escapeJson(): String =
        replace("\\", "\\\\")
            .replace("\"", "\\\"")

    companion object {
        const val INTERNAL_API_AUTHORITY = "ROLE_INTERNAL_API"
        private val INTERNAL_API_PATH_PREFIXES = listOf("/internal/", "/api/v1/admin/")
        private const val ADMIN_AUTH_PATH_PREFIX = "/api/v1/admin/auth/"
        private const val ADMIN_ACCOUNT_PATH = "/api/v1/admin/admin-accounts"
        private const val INTERNAL_API_PRINCIPAL = "internal-api"
        private const val BEARER_PREFIX = "Bearer "
    }
}
