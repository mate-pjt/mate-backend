package kr.co.mate.mate_api.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum NaraApiErrorCode implements ErrorCode {

    API_SERVER_ERROR(HttpStatus.SERVICE_UNAVAILABLE, "N001", "나라장터 API 서버 통신 중 오류가 발생했습니다."),
    API_RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "N002", "나라장터 API 일일 호출 횟수를 초과했습니다."),
    API_INVALID_KEY(HttpStatus.UNAUTHORIZED, "N003", "유효하지 않은 나라장터 API 키입니다."),
    API_BAD_REQUEST(HttpStatus.BAD_REQUEST, "N004", "나라장터 API 요청 파라미터가 잘못되었습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;
}
