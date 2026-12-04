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
import org.springframework.web.util.UrlPathHelper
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
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.decodedPath()
        return path != INTERNAL_MAIL_HEALTH_PATH && INTERNAL_API_PATH_PREFIXES.none(path::startsWith)
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val configuredToken = properties.ingestionToken.trim()
        val path = request.decodedPath()
        val requiresConfiguredToken = path == INTERNAL_MAIL_HEALTH_PATH || path.isAdminAccountPath()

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

    /**
     * 컨트롤러 매칭과 같은 기준으로 경로를 본다. 퍼센트 인코딩(예: %61dmin-accounts)과 세미콜론 덧붙임을 풀어,
     * 필터에서는 다른 경로로 보이고 컨트롤러에서는 같은 경로로 보이는 틈을 막는다.
     */
    private fun HttpServletRequest.decodedPath(): String = UrlPathHelper.defaultInstance.getPathWithinApplication(this)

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
        private const val ADMIN_ACCOUNT_PATH = "/api/v1/admin/admin-accounts"
        private const val INTERNAL_API_PRINCIPAL = "internal-api"
        private const val BEARER_PREFIX = "Bearer "
    }
}
