package kr.co.mate.mate_api.global.client.nara;

import kr.co.mate.mate_api.global.client.nara.dto.NaraApiResponse;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidBaseAmountDto;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidRegionDto;
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties;
import kr.co.mate.mate_api.global.logging.AppLog;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.retry.annotation.Backoff;
import org.springframework.retry.annotation.Retryable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Collections;
import java.util.List;

/**
 * 나라장터 공공데이터 OpenAPI 클라이언트.
 * RestClient를 사용하여 가상 스레드(Virtual Thread) 환경에 최적화된 동기/논블로킹 호출을 수행합니다.
 * 오류 발생 시 Spring Retry를 통해 일시적인 네트워크 오류 및 서버 에러를 자동 복구합니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NaraMarketClient {

    private final RestClient restClient;
    private final NaraMarketProperties properties;
    
    // API Endpoints
    private static final String PATH_BID_NOTICE_LIST = "/getBidPblancListInfoCnstwk";
    private static final String PATH_BID_BASE_AMOUNT = "/getBidPblancListInfoCnstwkBsisAmount";
    private static final String PATH_BID_REGION = "/getBidPblancListInfoPrtcptPsblRgn";
    
    // API Parameter Keys
    private static final String PARAM_SERVICE_KEY = "serviceKey";
    private static final String PARAM_INQRY_DIV = "inqryDiv";
    private static final String PARAM_INQRY_BGN_DT = "inqryBgnDt";
    private static final String PARAM_INQRY_END_DT = "inqryEndDt";
    private static final String PARAM_PAGE_NO = "pageNo";
    private static final String PARAM_NUM_OF_ROWS = "numOfRows";
    private static final String PARAM_TYPE = "type";
    private static final String PARAM_BID_NTCE_NO = "bidNtceNo";
    
    // API Constant Values
    private static final String VALUE_TYPE_JSON = "json";
    private static final String VALUE_INQRY_DIV_NEW = "1";

    /**
     * 입찰공고 목록을 조회합니다.
     *
     * @param inqryDiv 검색 조건 (1: 신규공고 등)
     * @param inqryBgnDt 조회 시작 일시 (yyyyMMddHHmm)
     * @param inqryEndDt 조회 종료 일시 (yyyyMMddHHmm)
     * @param pageNo 페이지 번호
     * @return 입찰공고 DTO 목록 (오류나 데이터가 없을 경우 빈 리스트 반환)
     */
    @Retryable(
            retryFor = {ResourceAccessException.class, RestClientResponseException.class},
            maxAttempts = 3,
            backoff = @Backoff(delayExpression = "${mate.api.nara.retry-delay:2000}")
    )
    public List<NaraBidNoticeDto> getBidNotices(String inqryDiv, String inqryBgnDt, String inqryEndDt, int pageNo) {
        URI uri = UriComponentsBuilder.fromUriString(properties.baseUrl() + PATH_BID_NOTICE_LIST)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey())
                .queryParam(PARAM_INQRY_DIV, inqryDiv)
                .queryParam(PARAM_INQRY_BGN_DT, inqryBgnDt)
                .queryParam(PARAM_INQRY_END_DT, inqryEndDt)
                .queryParam(PARAM_PAGE_NO, pageNo)
                .queryParam(PARAM_NUM_OF_ROWS, properties.pageSize())
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true).toUri();

        return fetch(uri, new ParameterizedTypeReference<NaraApiResponse<NaraBidNoticeDto>>() {});
    }

    /**
     * 특정 입찰공고의 기초금액(순공사원가 등)을 조회합니다.
     *
     * @param bidNtceNo 입찰공고번호
     * @return 기초금액 DTO 목록
     */
    @Retryable(
            retryFor = {ResourceAccessException.class, RestClientResponseException.class},
            maxAttempts = 3,
            backoff = @Backoff(delayExpression = "${mate.api.nara.retry-delay:2000}")
    )
    public List<NaraBidBaseAmountDto> getBaseAmounts(String bidNtceNo) {
        URI uri = UriComponentsBuilder.fromUriString(properties.baseUrl() + PATH_BID_BASE_AMOUNT)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey())
                .queryParam(PARAM_INQRY_DIV, VALUE_INQRY_DIV_NEW)
                .queryParam(PARAM_BID_NTCE_NO, bidNtceNo)
                .queryParam(PARAM_PAGE_NO, 1)
                .queryParam(PARAM_NUM_OF_ROWS, 10)
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true).toUri();

        return fetch(uri, new ParameterizedTypeReference<NaraApiResponse<NaraBidBaseAmountDto>>() {});
    }

    /**
     * 특정 입찰공고의 참가 가능 지역 목록을 조회합니다.
     *
     * @param bidNtceNo 입찰공고번호
     * @return 참가 가능 지역 DTO 목록
     */
    @Retryable(
            retryFor = {ResourceAccessException.class, RestClientResponseException.class},
            maxAttempts = 3,
            backoff = @Backoff(delayExpression = "${mate.api.nara.retry-delay:2000}")
    )
    public List<NaraBidRegionDto> getParticipationRegions(String bidNtceNo) {
        URI uri = UriComponentsBuilder.fromUriString(properties.baseUrl() + PATH_BID_REGION)
                .queryParam(PARAM_SERVICE_KEY, properties.serviceKey())
                .queryParam(PARAM_INQRY_DIV, VALUE_INQRY_DIV_NEW)
                .queryParam(PARAM_BID_NTCE_NO, bidNtceNo)
                .queryParam(PARAM_PAGE_NO, 1)
                .queryParam(PARAM_NUM_OF_ROWS, 100)
                .queryParam(PARAM_TYPE, VALUE_TYPE_JSON)
                .build(true).toUri();

        return fetch(uri, new ParameterizedTypeReference<NaraApiResponse<NaraBidRegionDto>>() {});
    }

    /**
     * API 호출 로직 (내부 메서드).
     * @param uri 호출할 전체 URI
     * @param responseType 파싱할 응답 타입 래퍼
     * @return 파싱된 내부 Item 목록
     */
    private <T> List<T> fetch(URI uri, ParameterizedTypeReference<NaraApiResponse<T>> responseType) {
        try {
            NaraApiResponse<T> response = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .body(responseType);

            return validateAndExtractItems(response);

        } catch (RestClientResponseException e) {
            handleHttpError(e.getStatusCode(), uri, e);
            throw e; // 5xx일 경우 Retryable에 의해 재시도됨
        } catch (ResourceAccessException e) {
            AppLog.warn(log, "NARA_API_NETWORK_ERROR", "네트워크/타임아웃 에러. 재시도 수행 예정", e);
            throw e; // Retryable에 의해 재시도됨
        } catch (kr.co.mate.mate_api.global.exception.MateException e) {
            throw e; // 4xx 에러 등 비즈니스 예외는 즉시 전파
        } catch (Exception e) {
            AppLog.error(log, "NARA_API_UNKNOWN_ERROR", "알 수 없는 에러 발생", e);
            throw new kr.co.mate.mate_api.global.exception.MateException(kr.co.mate.mate_api.global.exception.NaraApiErrorCode.API_SERVER_ERROR, "알 수 없는 에러: " + e.getMessage());
        }
    }

    /**
     * API 응답 바디의 Header 값(ResultCode)을 검증하고 실제 Item 목록을 추출합니다.
     */
    private <T> List<T> validateAndExtractItems(NaraApiResponse<T> response) {
        if (response == null || response.response() == null) {
            throw new kr.co.mate.mate_api.global.exception.MateException(kr.co.mate.mate_api.global.exception.NaraApiErrorCode.API_SERVER_ERROR, "API 응답이 비어있습니다.");
        }

        NaraApiResponse.Header header = response.response().header();
        if (header != null) {
            kr.co.mate.mate_api.global.client.nara.enums.NaraApiResultCode resultCode = 
                    kr.co.mate.mate_api.global.client.nara.enums.NaraApiResultCode.from(header.resultCode());
            
            // 전략 패턴: Enum 내부에서 응답 코드에 맞는 에러 로깅 및 예외 발생 처리
            try {
                resultCode.validate(header.resultMsg());
            } catch (kr.co.mate.mate_api.global.exception.MateException e) {
                AppLog.error(log, "NARA_API_ERROR_RESPONSE", "나라장터 API 오류 반환: " + e.getMessage(), null);
                throw e; // 검증 실패 시 상위로 예외 던짐
            }
        }

        if (response.response().body() != null && response.response().body().items() != null) {
            return response.response().body().items();
        }
        return Collections.emptyList();
    }

    /**
     * HTTP 상태 코드에 따른 분기 처리.
     * 4xx 에러 중 429를 제외한 경우는 재시도가 의미 없으므로 즉시 예외를 발생시킵니다.
     */
    private void handleHttpError(org.springframework.http.HttpStatusCode status, URI uri, Exception e) {
        if (status.is4xxClientError()) {
            if (status.value() == 429) {
                AppLog.warn(log, "NARA_API_RATE_LIMIT_429", "429 Too Many Requests 발생", e);
            } else {
                AppLog.error(log, "NARA_API_CLIENT_ERROR", "클라이언트 요청 에러 (4xx)", e);
                // 4xx 에러는 재시도하지 않도록 MateException으로 감싸서 던짐 (@Retryable 조건 회피)
                throw new kr.co.mate.mate_api.global.exception.MateException(kr.co.mate.mate_api.global.exception.NaraApiErrorCode.API_BAD_REQUEST, "잘못된 API 요청 (상태코드: " + status.value() + ")");
            }
        } else if (status.is5xxServerError()) {
            AppLog.warn(log, "NARA_API_SERVER_ERROR_5XX", "서버 에러 (5xx), 재시도 예정", e);
        }
    }
}
