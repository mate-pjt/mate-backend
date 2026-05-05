package kr.co.mate.mate_api.global.client.nara

import kr.co.mate.mate_api.global.config.RestClientConfig
import kr.co.mate.mate_api.global.config.properties.NaraMarketProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraApiErrorCode
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.retry.annotation.EnableRetry
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.junit.jupiter.SpringExtension
import java.util.function.Consumer

@ExtendWith(SpringExtension::class)
@ContextConfiguration(
    classes = [
        NaraMarketClientTest.TestConfig::class,
        RestClientConfig::class,
        NaraMarketClient::class,
    ],
)
@EnableConfigurationProperties(NaraMarketProperties::class)
@TestPropertySource(
    properties = [
        "mate.api.nara-market.service-key=test-key",
        "mate.api.nara-market.page-size=10",
    ],
)
class NaraMarketClientTest {
    @Configuration
    @EnableRetry(proxyTargetClass = true)
    class TestConfig

    companion object {
        lateinit var mockWebServer: MockWebServer

        @JvmStatic
        @BeforeAll
        fun startMockServer() {
            mockWebServer = MockWebServer()
            mockWebServer.start()
        }

        @JvmStatic
        @AfterAll
        fun stopMockServer() {
            mockWebServer.shutdown()
        }

        @JvmStatic
        @DynamicPropertySource
        fun overrideProperties(registry: DynamicPropertyRegistry) {
            registry.add("mate.api.nara-market.base-url") {
                mockWebServer.url("/").toString().replace(Regex("/$"), "")
            }
            registry.add("mate.api.nara.retry-delay") { "0" }
        }
    }

    @Autowired
    private lateinit var naraMarketClient: NaraMarketClient

    private var requestCountBefore: Int = 0

    @BeforeEach
    fun resetRequestCount() {
        requestCountBefore = mockWebServer.requestCount
    }

    private fun requestsMade(): Int = mockWebServer.requestCount - requestCountBefore

    @Test
    @DisplayName("정상 API 응답(resultCode=00) 시 DTO 리스트가 올바르게 파싱되어 반환된다")
    fun getBidNotices_Success_ParsesCorrectly() {
        val successJson =
            """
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
            """.trimIndent()

        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson),
        )

        val result = naraMarketClient.getBidNotices("1", "202401010000", "202401012359", 1)

        assertThat(result).hasSize(1)
        assertThat(result[0].bidNtceNo).isEqualTo("20240101001")
        assertThat(result[0].bidNtceNm).isEqualTo("테스트 건설공사 입찰")
        assertThat(result[0].asignBdgtAmt).isEqualTo(100000000L)
    }

    @Test
    @DisplayName("getBaseAmounts 정상 응답 파싱")
    fun getBaseAmounts_Success_ParsesCorrectly() {
        val successJson =
            """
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
            """.trimIndent()

        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson),
        )

        val result = naraMarketClient.getBaseAmounts("20240101001")

        assertThat(result).hasSize(1)
    }

    @Test
    @DisplayName("getParticipationRegions 정상 응답 파싱")
    fun getParticipationRegions_Success_ParsesCorrectly() {
        val successJson =
            """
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
            """.trimIndent()

        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson),
        )

        val result = naraMarketClient.getParticipationRegions("20240101001")

        assertThat(result).hasSize(1)
    }

    @Test
    @DisplayName("정상 응답이지만 items가 비어있으면 빈 리스트를 반환한다")
    fun getBidNotices_EmptyItems_ReturnsEmptyList() {
        val emptyItemsJson =
            """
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
            """.trimIndent()

        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(emptyItemsJson),
        )

        val result = naraMarketClient.getBidNotices("1", "202401010000", "202401012359", 1)

        assertThat(result).isEmpty()
    }

    @Test
    @DisplayName("응답 바디가 null이면 MateException(API_SERVER_ERROR)을 던진다")
    fun getBidNotices_NullBody_ThrowsApiServerError() {
        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody("{}"),
        )

        assertThatThrownBy { naraMarketClient.getBidNotices("1", "2024", "2024", 1) }
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { e ->
                    assertThat((e as MateException).errorCode).isEqualTo(NaraApiErrorCode.API_SERVER_ERROR)
                },
            )
    }

    @Test
    @DisplayName("API resultCode=22(트래픽 초과)이면 재시도 없이 즉시 MateException을 던진다")
    fun getBidNotices_RateLimitExceeded_ThrowsImmediately() {
        val rateLimitJson =
            """
            {
              "response": {
                "header": {
                  "resultCode": "22",
                  "resultMsg": "LIMITED NUMBER OF SERVICE REQUESTS EXCEEDS ERROR."
                }
              }
            }
            """.trimIndent()

        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(rateLimitJson),
        )

        assertThatThrownBy { naraMarketClient.getBidNotices("1", "2024", "2024", 1) }
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { e ->
                    assertThat((e as MateException).errorCode).isEqualTo(NaraApiErrorCode.API_RATE_LIMIT_EXCEEDED)
                },
            )
    }

    @Test
    @DisplayName("HTTP 500 에러가 3번 연속 발생하면 maxAttempts(3) 후 최종 예외가 전파된다")
    fun getBidNotices_500Error_Retries3TimesThenFails() {
        mockWebServer.enqueue(MockResponse().setResponseCode(500))
        mockWebServer.enqueue(MockResponse().setResponseCode(500))
        mockWebServer.enqueue(MockResponse().setResponseCode(500))

        assertThatThrownBy { naraMarketClient.getBidNotices("1", "2024", "2024", 1) }
            .isInstanceOf(Exception::class.java)

        assertThat(requestsMade()).isEqualTo(3)
    }

    @Test
    @DisplayName("HTTP 500 에러 2번 후 3번째에 성공하면 정상 결과를 반환한다 (Self-Healing)")
    fun getBidNotices_500Error_SuccessOn3rdAttempt() {
        val successJson =
            """
            {
              "response": {
                "header": {"resultCode": "00", "resultMsg": "NORMAL SERVICE."},
                "body": {
                  "items": [{"bidNtceNo": "HEALED-001"}],
                  "numOfRows": 10, "pageNo": 1, "totalCount": 1
                }
              }
            }
            """.trimIndent()

        mockWebServer.enqueue(MockResponse().setResponseCode(500))
        mockWebServer.enqueue(MockResponse().setResponseCode(500))
        mockWebServer.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/json")
                .setResponseCode(200)
                .setBody(successJson),
        )

        val result = naraMarketClient.getBidNotices("1", "202401010000", "202401012359", 1)

        assertThat(result).hasSize(1)
        assertThat(result[0].bidNtceNo).isEqualTo("HEALED-001")
        assertThat(requestsMade()).isEqualTo(3)
    }

    @Test
    @DisplayName("HTTP 400 Bad Request 시 재시도 없이 즉시 MateException(API_BAD_REQUEST)을 던진다")
    fun getBidNotices_400BadRequest_ThrowsImmediately() {
        mockWebServer.enqueue(MockResponse().setResponseCode(400))

        assertThatThrownBy { naraMarketClient.getBidNotices("1", "2024", "2024", 1) }
            .isInstanceOf(MateException::class.java)
            .satisfies(
                Consumer { e ->
                    assertThat((e as MateException).errorCode).isEqualTo(NaraApiErrorCode.API_BAD_REQUEST)
                },
            )

        assertThat(requestsMade()).isEqualTo(1)
    }
}
