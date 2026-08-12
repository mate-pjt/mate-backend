package kr.co.mate.mate_api.adapter.input.web.auth

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.util.Collections

/** Cookie credential을 변경하는 refresh·logout 요청의 Origin을 exact frontend origin과 비교한다. */
@Component
class AuthenticationRequestOriginValidator(
    private val properties: AuthenticationHttpProperties,
) {
    /** Origin 생략을 허용한 환경 외에는 정확히 한 개의 분리되지 않은 exact origin만 허용한다. */
    fun validate(request: HttpServletRequest) {
        val origins = Collections.list(request.getHeaders(ORIGIN_HEADER))
        if (origins.isEmpty() && !properties.refreshOriginRequired) {
            return
        }
        val allowed =
            origins.size == 1 &&
                !origins.single().contains(',') &&
                origins.single() == properties.frontendOrigin
        if (!allowed) {
            throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
    }

    private companion object {
        const val ORIGIN_HEADER = "Origin"
    }
}
