package kr.co.mate.mate_api.global.exception

import kr.co.mate.mate_api.global.common.CommonResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.context.support.StaticMessageSource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.servlet.resource.NoResourceFoundException

class GlobalExceptionHandlerTest {
    private val exceptionHandler: GlobalExceptionHandler

    init {
        val messageSource = StaticMessageSource()
        this.exceptionHandler = GlobalExceptionHandler(messageSource)
    }

    @Test
    @DisplayName("MateException 발생 시 정의된 ErrorCode 스펙으로 응답한다")
    fun handleMateException() {
        val exception = MateException(GlobalErrorCode.FORBIDDEN)

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleMateException(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.isSuccess).isFalse()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.FORBIDDEN.code)
        assertThat(response.body?.message).isEqualTo(GlobalErrorCode.FORBIDDEN.message)
    }

    @Test
    fun `429 with retry seconds exposes header and optional response field only`() {
        val response =
            exceptionHandler.handleMateException(
                MateException(AuthenticationErrorCode.EMAIL_VERIFICATION_RATE_LIMITED, 42),
            )

        assertThat(response.headers.getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("42")
        assertThat(response.body?.retryAfterSeconds).isEqualTo(42)

        val forbidden = exceptionHandler.handleMateException(MateException(GlobalErrorCode.FORBIDDEN))
        assertThat(forbidden.headers.getFirst(HttpHeaders.RETRY_AFTER)).isNull()
        assertThat(forbidden.body?.retryAfterSeconds).isNull()
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드 호출 시 405 상태 코드로 응답한다")
    fun handleMethodNotAllowedException() {
        val exception = HttpRequestMethodNotSupportedException("POST")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleMethodNotAllowed(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.METHOD_NOT_ALLOWED.code)
    }

    @Test
    @DisplayName("존재하지 않는 URL 호출 시 404 상태 코드로 응답한다")
    fun handleNoResourceFoundException() {
        val exception = NoResourceFoundException(HttpMethod.GET, "/not-found", "/not-found")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleNoResourceFound(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND.code)
    }

    @Test
    @DisplayName("처리되지 않은 예외(Exception) 발생 시 500 상태 코드로 응답한다")
    fun handleUnhandledException() {
        val exception = RuntimeException("의도되지 않은 예외")

        val response: ResponseEntity<CommonResponse<Unit>> = exceptionHandler.handleException(exception)

        assertThat(response.statusCode).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR)
        assertThat(response.body).isNotNull()
        assertThat(response.body?.code).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR.code)
    }
}
