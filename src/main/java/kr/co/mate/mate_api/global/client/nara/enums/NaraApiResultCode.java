package kr.co.mate.mate_api.global.client.nara.enums;

import kr.co.mate.mate_api.global.exception.MateException;
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;

@Getter
@RequiredArgsConstructor
public enum NaraApiResultCode {
    NORMAL_SERVICE("00", "정상"),
    APPLICATION_ERROR("01", "어플리케이션 에러"),
    DB_ERROR("02", "데이터베이스 에러"),
    NO_DATA("03", "데이터 없음"),
    HTTP_ERROR("04", "HTTP 에러"),
    SERVICE_TIMEOUT("05", "서비스 연결 실패"),
    INVALID_REQUEST_PARAMETER_ERROR("10", "잘못된 요청 파라미터"),
    NO_MANDATORY_REQUEST_PARAMETERS_ERROR("11", "필수 파라미터 누락"),
    NO_OPENAPI_SERVICE_ERROR("12", "해당 오픈 API 서비스 없음"),
    SERVICE_ACCESS_DENIED_ERROR("20", "서비스 접근 거부"),
    TEMPORARILY_DISABLE_THE_API_KEY_ERROR("21", "일시적으로 API 키 비활성화"),
    LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR("22", "서비스 요청 제한 횟수 초과"),
    SERVICE_KEY_IS_NOT_REGISTERED_ERROR("30", "등록되지 않은 서비스 키"),
    DEADLINE_HAS_EXPIRED_ERROR("31", "기한 만료된 서비스 키"),
    UNREGISTERED_IP_ERROR("32", "등록되지 않은 IP"),
    UNSIGNED_CALL_ERROR("33", "서명되지 않은 호출"),
    UNKNOWN("99", "알 수 없는 에러");

    private final String code;
    private final String description;

    public static NaraApiResultCode from(String code) {
        return Arrays.stream(values())
                .filter(resultCode -> resultCode.getCode().equals(code))
                .findFirst()
                .orElse(UNKNOWN);
    }

    /**
     * 응답 코드에 따른 검증 및 예외 발생 전략 (Strategy Pattern)
     */
    public void validate(String resultMsg) {
        switch (this) {
            case NORMAL_SERVICE:
            case NO_DATA:
                // 정상 또는 데이터 없음의 경우 예외 없이 통과
                break;
                
            case LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR:
                throw new MateException(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED, resultMsg);
                
            case INVALID_REQUEST_PARAMETER_ERROR:
            case NO_MANDATORY_REQUEST_PARAMETERS_ERROR:
            case SERVICE_ACCESS_DENIED_ERROR:
            case NO_OPENAPI_SERVICE_ERROR:
            case SERVICE_KEY_IS_NOT_REGISTERED_ERROR:
            case DEADLINE_HAS_EXPIRED_ERROR:
            case UNREGISTERED_IP_ERROR:
            case TEMPORARILY_DISABLE_THE_API_KEY_ERROR:
            case UNSIGNED_CALL_ERROR:
                throw new MateException(NaraApiErrorCode.API_INVALID_KEY, this.description + " - " + resultMsg);
                
            case APPLICATION_ERROR:
            case DB_ERROR:
            case HTTP_ERROR:
            case SERVICE_TIMEOUT:
            case UNKNOWN:
            default:
                throw new MateException(NaraApiErrorCode.API_SERVER_ERROR, this.description + " - " + resultMsg);
        }
    }
}
