package kr.co.mate.mate_api.global.client.nara;

import kr.co.mate.mate_api.global.client.nara.dto.NaraApiResponse;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidBaseAmountDto;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidNoticeDto;
import kr.co.mate.mate_api.global.client.nara.dto.NaraBidRegionDto;
import kr.co.mate.mate_api.global.exception.MateException;
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode;
import kr.co.mate.mate_api.global.config.RestClientConfig;
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.annotation.EnableRetry;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * NaraMarketClient 논리적 그룹 1 (초경량 테스트 환경 + Happy Path 검증)
 * DB(Flyway/JPA)를 띄우지 않고, 외부 API 클라이언트와 AOP(Retry)만 로드하여 초고속으로 검증합니다.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = {
        NaraMarketClientTest.TestConfig.class,
        RestClientConfig.class,
        NaraMarketClient.class
})
@EnableConfigurationProperties(NaraMarketProperties.class)
@TestPropertySource(properties = {
        "mate.api.nara-market.service-key=test-key",
        "mate.api.nara-market.page-size=10"
})
class NaraMarketClientTest {

    /**
     * @Retryable이 작동하려면 AOP 프록시가 필요하므로, 테스트 전용 설정 클래스에서 @EnableRetry를 켭니다.
     */
    @Configuration
    @EnableRetry(proxyTargetClass = true)
    static class TestConfig {}

    static MockWebServer mockWebServer;

    @Autowired
    private NaraMarketClient naraMarketClient;

    private int requestCountBefore;

    @BeforeEach
    void resetRequestCount() {
        requestCountBefore = mockWebServer.getRequestCount();
    }

    /** 현재 테스트에서 발생한 요청 수만 반환 */
    private int requestsMade() {
        return mockWebServer.getRequestCount() - requestCountBefore;
    }

    @BeforeAll
    static void startMockServer() throws IOException {
        mockWebServer = new MockWebServer();
        mockWebServer.start();
    }

    @AfterAll
    static void stopMockServer() throws IOException {
        mockWebServer.shutdown();
    }

    /**
     * 동적으로 할당된 MockWebServer의 랜덤 포트 주소를 Property에 주입합니다.
     */
    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("mate.api.nara-market.base-url",
                () -> mockWebServer.url("/").toString().replaceAll("/$", ""));
        registry.add("mate.api.nara.retry-delay", () -> "0"); // 테스트 속도를 위해 재시도 딜레이 0
    }

    @Test
    @DisplayName("정상 API 응답(resultCode=00) 시 DTO 리스트가 올바르게 파싱되어 반환된다")
    void getBidNotices_Success_ParsesCorrectly() {
        // given
        String successJson = """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                    "body": {
                      "items": [
                        {
                          "bidNtceNo": "20240101001",
                          "bidNtceOrd": "00",
                          "bidNtceNm": "테스트 건설공사 입찰",
                          "ntceKindNm": "일반경쟁",
                          "asignBdgtAmt": 100000000
                        }
                      ],
                      "numOfRows": 10,
                      "pageNo": 1,
                      "totalCount": 1
                    }
                  }
                }
                """;
                
        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson));

        // when
        List<NaraBidNoticeDto> result = naraMarketClient.getBidNotices(
                "1", "202401010000", "202401012359", 1);

        // then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).bidNtceNo()).isEqualTo("20240101001");
        assertThat(result.get(0).bidNtceNm()).isEqualTo("테스트 건설공사 입찰");
        assertThat(result.get(0).asignBdgtAmt()).isEqualTo(100000000L);
    }

    @Test
    @DisplayName("getBaseAmounts 정상 응답 파싱")
    void getBaseAmounts_Success_ParsesCorrectly() {
        // given
        String successJson = """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                    "body": {
                      "items": [
                        {
                          "bidNtceNo": "20240101001",
                          "bidNtceOrd": "00",
                          "bsisAmount": 100000000
                        }
                      ],
                      "numOfRows": 10,
                      "pageNo": 1,
                      "totalCount": 1
                    }
                  }
                }
                """;
                
        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson));

        // when
        List<NaraBidBaseAmountDto> result = naraMarketClient.getBaseAmounts("20240101001");

        // then
        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("getParticipationRegions 정상 응답 파싱")
    void getParticipationRegions_Success_ParsesCorrectly() {
        // given
        String successJson = """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                    "body": {
                      "items": [
                        {
                          "bidNtceNo": "20240101001",
                          "bidNtceOrd": "00",
                          "prtcptPsblRgnNm": "서울특별시"
                        }
                      ],
                      "numOfRows": 10,
                      "pageNo": 1,
                      "totalCount": 1
                    }
                  }
                }
                """;
                
        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson));

        // when
        List<NaraBidRegionDto> result = naraMarketClient.getParticipationRegions("20240101001");

        // then
        assertThat(result).hasSize(1);
    }

    // ──────────────────────────────────────────────────────────────
    // 그룹 2: 논리적 예외 발생 시나리오
    // ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("정상 응답이지만 items가 비어있으면 빈 리스트를 반환한다")
    void getBidNotices_EmptyItems_ReturnsEmptyList() {
        // given
        String emptyItemsJson = """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                    "body": {
                      "items": [],
                      "numOfRows": 10,
                      "pageNo": 1,
                      "totalCount": 0
                    }
                  }
                }
                """;

        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(emptyItemsJson));

        // when
        List<NaraBidNoticeDto> result = naraMarketClient.getBidNotices(
                "1", "202401010000", "202401012359", 1);

        // then
        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("응답 바디가 null이면 MateException(API_SERVER_ERROR)을 던진다")
    void getBidNotices_NullBody_ThrowsApiServerError() {
        // given: response 자체가 null인 경우 (빈 JSON 또는 파싱 불가)
        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody("{}"));

        // when & then
        assertThatThrownBy(() -> naraMarketClient.getBidNotices("1", "2024", "2024", 1))
                .isInstanceOf(MateException.class)
                .satisfies(e -> assertThat(((MateException) e).getErrorCode())
                        .isEqualTo(NaraApiErrorCode.API_SERVER_ERROR));
    }

    @Test
    @DisplayName("API resultCode=22(트래픽 초과)이면 재시도 없이 즉시 MateException을 던진다")
    void getBidNotices_RateLimitExceeded_ThrowsImmediately() {
        // given
        String rateLimitJson = """
                {
                  "response": {
                    "header": {
                      "resultCode": "22",
                      "resultMsg": "LIMITED NUMBER OF SERVICE REQUESTS EXCEEDS ERROR."
                    }
                  }
                }
                """;

        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(rateLimitJson));

        // when & then
        assertThatThrownBy(() -> naraMarketClient.getBidNotices("1", "2024", "2024", 1))
                .isInstanceOf(MateException.class)
                .satisfies(e -> assertThat(((MateException) e).getErrorCode())
                        .isEqualTo(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED));
    }

    // ──────────────────────────────────────────────────────────────
    // 그룹 3: 네트워크 및 서버 에러 / 재시도 시나리오
    // ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("HTTP 500 에러가 3번 연속 발생하면 maxAttempts(3) 후 최종 예외가 전파된다")
    void getBidNotices_500Error_Retries3TimesThenFails() {
        // given: 3번 모두 500 에러
        mockWebServer.enqueue(new MockResponse().setResponseCode(500));
        mockWebServer.enqueue(new MockResponse().setResponseCode(500));
        mockWebServer.enqueue(new MockResponse().setResponseCode(500));

        // when & then
        assertThatThrownBy(() -> naraMarketClient.getBidNotices("1", "2024", "2024", 1))
                .isInstanceOf(Exception.class);

        // 정확히 3번 호출되었는지 검증 (초기 1회 + 재시도 2회 = maxAttempts 3)
        assertThat(requestsMade()).isEqualTo(3);
    }

    @Test
    @DisplayName("HTTP 500 에러 2번 후 3번째에 성공하면 정상 결과를 반환한다 (Self-Healing)")
    void getBidNotices_500Error_SuccessOn3rdAttempt() {
        // given: 2번 실패 후 3번째 성공
        String successJson = """
                {
                  "response": {
                    "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                    "body": {
                      "items": [{"bidNtceNo": "HEALED-001"}],
                      "numOfRows": 10, "pageNo": 1, "totalCount": 1
                    }
                  }
                }
                """;

        mockWebServer.enqueue(new MockResponse().setResponseCode(500));
        mockWebServer.enqueue(new MockResponse().setResponseCode(500));
        mockWebServer.enqueue(new MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson));

        // when
        List<NaraBidNoticeDto> result = naraMarketClient.getBidNotices(
                "1", "202401010000", "202401012359", 1);

        // then: 복구 성공
        assertThat(result).hasSize(1);
        assertThat(result.get(0).bidNtceNo()).isEqualTo("HEALED-001");
        assertThat(requestsMade()).isEqualTo(3);
    }

    // ──────────────────────────────────────────────────────────────
    // 그룹 4: 클라이언트 에러 시나리오 (재시도 안 함)
    // ──────────────────────────────────────────────────────────────

    @Test
    @DisplayName("HTTP 400 Bad Request 시 재시도 없이 즉시 MateException(API_BAD_REQUEST)을 던진다")
    void getBidNotices_400BadRequest_ThrowsImmediately() {
        // given
        mockWebServer.enqueue(new MockResponse().setResponseCode(400));

        // when & then
        assertThatThrownBy(() -> naraMarketClient.getBidNotices("1", "2024", "2024", 1))
                .isInstanceOf(MateException.class)
                .satisfies(e -> assertThat(((MateException) e).getErrorCode())
                        .isEqualTo(NaraApiErrorCode.API_BAD_REQUEST));

        // 재시도 없이 딱 1번만 호출되었는지 검증
        assertThat(requestsMade()).isEqualTo(1);
    }
}
