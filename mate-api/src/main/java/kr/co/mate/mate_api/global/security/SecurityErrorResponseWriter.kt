package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.ErrorCode
import org.slf4j.MDC
import org.springframework.http.MediaType
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets

/** Security filter 단계의 인증 실패를 MVC와 동일한 CommonResponse JSON으로 작성한다. */
class SecurityErrorResponseWriter(
    private val objectMapper: ObjectMapper,
) {
    /** JWT 같은 요청 credential을 포함하지 않고 오류 코드와 선택적인 trace ID만 직렬화한다. */
    fun write(
        response: HttpServletResponse,
        errorCode: ErrorCode,
    ) {
        response.status = errorCode.httpStatus.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.characterEncoding = StandardCharsets.UTF_8.name()
        objectMapper.writeValue(
            response.outputStream,
            CommonResponse.fail<Unit>(errorCode.code, errorCode.message, MDC.get(TRACE_ID_KEY)),
        )
    }

    private companion object {
        const val TRACE_ID_KEY = "traceId"
    }
}
