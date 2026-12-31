package kr.co.mate.mate_api.adapter.input.web.companyprofile

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.security.SecurityErrorResponseWriter
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.ObjectMapper

/**
 * 파일 업로드(multipart)는 조달업체 보고서 경로에서만 받고 나머지는 본문을 읽기 전에 415로 거절한다.
 *
 * 업로드 한도는 모든 경로에 함께 적용되고, Tomcat은 요청 매개변수만 읽어도 multipart 파일을 임시 공간에 저장한다.
 * 그래서 로그인 같은 공개 경로가 보고서용 큰 한도로 파일을 저장하지 않게 가장 앞에서 막는다.
 * 새 업로드 API를 만들면 [UPLOAD_PATH]와 함께 허용 경로로 추가한다.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class MultipartUploadPathFilter(
    objectMapper: ObjectMapper,
) : OncePerRequestFilter() {
    private val errorResponseWriter = SecurityErrorResponseWriter(objectMapper)

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        errorResponseWriter.write(response, GlobalErrorCode.UNSUPPORTED_MEDIA_TYPE)
    }

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val multipart = request.contentType?.trim()?.startsWith("multipart/", ignoreCase = true) == true
        return !multipart || request.requestURI.removePrefix(request.contextPath) == UPLOAD_PATH
    }

    private companion object {
        const val UPLOAD_PATH = "/api/v1/admin/procurement-company-report-snapshots"
    }
}
