package kr.co.mate.mate_api.global.exception;

import org.springframework.http.HttpStatus;

/**
 * 도메인(모듈)별로 에러 코드 Enum을 분리하여 관리하기 위해 사용됩니다.
 */
public interface ErrorCode {
    String getCode();
    String getMessage();
    HttpStatus getHttpStatus();
    
    default String getMessageKey() {
        return "error." + getCode();
    }
}
