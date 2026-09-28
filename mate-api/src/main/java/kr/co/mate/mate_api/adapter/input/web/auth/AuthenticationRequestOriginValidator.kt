package kr.co.mate.mate_api.adapter.input.web.auth

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.util.Collections

/** 로그인 완료·갱신·로그아웃 요청의 Origin을 허용된 프론트 주소와 정확히 비교한다. */
@Component
class AuthenticationRequestOriginValidator(
    private val properties: AuthenticationHttpProperties,
) {
    /**
     * 설정의 Origin 생략 허용 여부와 무관하게 하나의 허용된 Origin을 요구한다.
     * @param request 브라우저가 보낸 로그인 완료 요청
     * @return 허용 목록과 정확히 일치하는 단일 Origin
     * @throws MateException Origin이 없거나 중복·혼합되었거나 허용되지 않은 경우
     */
    fun requireOrigin(request: HttpServletRequest): String {
        val origin =
            request.getHeader(ORIGIN_HEADER)
                ?: throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        validate(request)
        return origin
    }

    /**
     * 인증 요청의 Origin이 프론트 허용 목록에 정확히 포함되는지 검사한다.
     * Origin 생략을 허용한 환경에서 헤더가 없을 때만 검사를 통과시킨다.
     * @param request 쿠키 인증을 사용하는 브라우저의 HTTP 요청
     * @throws MateException 필수 Origin이 없거나 중복·혼합·미허용 값이면 INVALID_REQUEST_ORIGIN
     */
    fun validate(request: HttpServletRequest) {
        val origins = Collections.list(request.getHeaders(ORIGIN_HEADER))
        if (origins.isEmpty() && !properties.refreshOriginRequired) {
            return
        }
        val allowed =
            origins.size == 1 &&
                !origins.single().contains(',') &&
                origins.single() in properties.allowedFrontendOrigins
        if (!allowed) {
            throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
    }

    private companion object {
        const val ORIGIN_HEADER = "Origin"
    }
}
