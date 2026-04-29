package kr.co.mate.mate_api.global.exception;

import kr.co.mate.mate_api.global.common.CommonResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import org.springframework.context.support.StaticMessageSource;
import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler exceptionHandler;

    public GlobalExceptionHandlerTest() {
        StaticMessageSource messageSource = new StaticMessageSource();
        // Since we don't need real translations for this test, an empty StaticMessageSource works fine.
        // It will return the defaultMessage provided to getMessage(), which is exactly what we need.
        this.exceptionHandler = new GlobalExceptionHandler(messageSource);
    }

    @Test
    @DisplayName("MateException 발생 시 정의된 ErrorCode 스펙으로 응답한다")
    void handleMateException() {
        // given
        MateException exception = new MateException(GlobalErrorCode.FORBIDDEN);

        // when
        ResponseEntity<CommonResponse<Void>> response = exceptionHandler.handleMateException(exception);

        // then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().isSuccess()).isFalse();
        assertThat(response.getBody().getCode()).isEqualTo(GlobalErrorCode.FORBIDDEN.getCode());
        assertThat(response.getBody().getMessage()).isEqualTo(GlobalErrorCode.FORBIDDEN.getMessage());
    }

    @Test
    @DisplayName("지원하지 않는 HTTP 메서드 호출 시 405 상태 코드로 응답한다")
    void handleMethodNotAllowedException() {
        // given
        HttpRequestMethodNotSupportedException exception = new HttpRequestMethodNotSupportedException("POST");

        // when
        ResponseEntity<CommonResponse<Void>> response = exceptionHandler.handleMethodNotAllowed(exception);

        // then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(GlobalErrorCode.METHOD_NOT_ALLOWED.getCode());
    }

    @Test
    @DisplayName("존재하지 않는 URL 호출 시 404 상태 코드로 응답한다")
    void handleNoResourceFoundException() {
        // given
        NoResourceFoundException exception = new NoResourceFoundException(org.springframework.http.HttpMethod.GET, "/not-found", "Not Found");

        // when
        ResponseEntity<CommonResponse<Void>> response = exceptionHandler.handleNoResourceFound(exception);

        // then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(GlobalErrorCode.RESOURCE_NOT_FOUND.getCode());
    }

    @Test
    @DisplayName("처리되지 않은 예외(Exception) 발생 시 500 상태 코드로 응답한다")
    void handleUnhandledException() {
        // given
        Exception exception = new RuntimeException("의도되지 않은 예외");

        // when
        ResponseEntity<CommonResponse<Void>> response = exceptionHandler.handleException(exception);

        // then
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getCode()).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR.getCode());
    }
}
