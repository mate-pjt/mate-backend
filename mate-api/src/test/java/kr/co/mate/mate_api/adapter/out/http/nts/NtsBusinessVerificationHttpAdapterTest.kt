package kr.co.mate.mate_api.adapter.out.http.nts

import kr.co.mate.mate_api.application.port.out.businessverification.NtsBusinessValidationCommand
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNtsProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.stream.Stream

class NtsBusinessVerificationHttpAdapterTest {
    private lateinit var server: MockWebServer
    private lateinit var adapter: NtsBusinessVerificationHttpAdapter

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        adapter = adapter(BusinessVerificationNtsProperties(serviceKey = SERVICE_KEY))
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `진위확인은 세 필드만 전송하고 valid code를 검증한다`() {
        server.enqueue(
            jsonResponse(
                """
                {
                  "status_code":"OK","request_cnt":1,"valid_cnt":1,
                  "data":[{"b_no":"1234567891","valid":"01","request_param":{"ignored":"secret"}}]
                }
                """.trimIndent(),
            ),
        )

        val result = adapter.validate(NtsBusinessValidationCommand("1234567891", "20200101", "테스트대표"))

        assertThat(result.validCode).isEqualTo("01")
        assertThat(result.checkedAt.toInstant()).isEqualTo(NOW)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/validate?serviceKey=public%2Bdata%2Ftest%3Dkey")
        assertThat(request.body.readUtf8())
            .contains("\"b_no\":\"1234567891\"", "\"start_dt\":\"20200101\"", "\"p_nm\":\"테스트대표\"")
            .doesNotContain("b_nm", "b_sector", "b_type", "b_adr")
    }

    @Test
    fun `상태조회는 계속사업자 code와 요청 사업자번호 exact 일치를 요구한다`() {
        server.enqueue(
            jsonResponse(
                """
                {
                  "status_code":"OK","request_cnt":1,"match_cnt":1,
                  "data":[{"b_no":"1234567891","b_stt_cd":"01"}]
                }
                """.trimIndent(),
            ),
        )

        val result = adapter.findStatus("1234567891")

        assertThat(result.statusCode).isEqualTo("01")
        assertThat(server.takeRequest().path).isEqualTo("/status?serviceKey=public%2Bdata%2Ftest%3Dkey")
    }

    @Test
    fun `HTTP 429와 과대 응답은 key 없는 안전한 실패 분류로 반환한다`() {
        server.enqueue(MockResponse().setResponseCode(429))
        assertThatThrownBy { adapter.findStatus("1234567891") }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_RATE_LIMITED)
                assertThat(it.message).doesNotContain(SERVICE_KEY, "1234567891")
            }

        adapter = adapter(BusinessVerificationNtsProperties(serviceKey = SERVICE_KEY, maxResponseBytes = 1024))
        server.enqueue(jsonResponse("x".repeat(1025)))
        assertThatThrownBy { adapter.findStatus("1234567891") }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_INVALID_RESPONSE)
            }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidValidationResponses")
    fun `빈 body와 JSON 구조 불일치는 민감값 없는 invalid response다`(
        scenario: String,
        responseBody: String,
    ) {
        server.enqueue(jsonResponse(responseBody))

        assertThatThrownBy {
            adapter.validate(NtsBusinessValidationCommand(BUSINESS_NUMBER, "20200101", "테스트대표"))
        }.describedAs(scenario)
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NTS_INVALID_RESPONSE)
                assertThat(it.message).doesNotContain(SERVICE_KEY, BUSINESS_NUMBER)
            }
    }

    private fun adapter(properties: BusinessVerificationNtsProperties) =
        NtsBusinessVerificationHttpAdapter(
            RestClient
                .builder()
                .baseUrl(server.url("/").toString().trimEnd('/'))
                .requestFactory(SimpleClientHttpRequestFactory())
                .build(),
            properties,
            JsonMapper.builder().build(),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )

    private fun jsonResponse(body: String): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        const val SERVICE_KEY = "public+data/test=key"
        const val BUSINESS_NUMBER = "1234567891"
        val NOW: Instant = Instant.parse("2026-08-13T01:02:03Z")

        @JvmStatic
        fun invalidValidationResponses(): Stream<Arguments> =
            Stream.of(
                Arguments.of("empty body", ""),
                Arguments.of("truncated JSON", "{\"status_code\":\"OK\""),
                Arguments.of("malformed JSON", "not-json"),
                Arguments.of(
                    "data count mismatch",
                    """{"status_code":"OK","request_cnt":1,"valid_cnt":1,"data":[]}""",
                ),
                Arguments.of(
                    "request count mismatch",
                    """{"status_code":"OK","request_cnt":2,"valid_cnt":1,"data":[{"b_no":"1234567891","valid":"01"}]}""",
                ),
                Arguments.of(
                    "business number mismatch",
                    """{"status_code":"OK","request_cnt":1,"valid_cnt":1,"data":[{"b_no":"9999999999","valid":"01"}]}""",
                ),
            )
    }
}
