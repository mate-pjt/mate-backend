package kr.co.mate.mate_api.adapter.out.http.nara.statistics

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileEnrichmentTargetBusinessNumber
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.out.companyprofile.PublicProcurementStatisticsFailureCategory
import kr.co.mate.mate_api.global.config.properties.PublicProcurementStatisticsProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class PublicProcurementStatisticsHttpAdapterTest {
    private lateinit var server: MockWebServer
    private lateinit var adapter: PublicProcurementStatisticsHttpAdapter

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        adapter = adapter(PublicProcurementStatisticsProperties(serviceKey = SERVICE_KEY))
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `공식 operation은 exact 기간과 업체번호를 보내고 linkSystmCd를 생략한다`() {
        server.enqueue(jsonResponse(successEnvelope(1, aggregateItem())))

        val result = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.Found

        assertThat(result.value.constructionContractCount.toString()).isEqualTo("12")
        assertThat(result.value.constructionContractAmount.toString()).isEqualTo("1234567890")
        val request = server.takeRequest()
        assertThat(request.path)
            .startsWith("/getPrcrmntEntrprsAccotBsnsObjAccotArslt?")
            .contains(
                "srchBssYmBgn=202601",
                "srchBssYmEnd=202608",
                "corpUntyNo=$BUSINESS_NUMBER",
                "type=json",
                "pageNo=1",
                "numOfRows=100",
                "serviceKey=public%2Bdata%2Ftest%3Dkey",
            ).doesNotContain("linkSystmCd")
        assertThat(result.toString()).doesNotContain(BUSINESS_NUMBER, "1234567890", SERVICE_KEY)
    }

    @Test
    fun `pagination은 total을 고정하고 여러 system row 중 전체 한 건만 채택한다`() {
        adapter = adapter(PublicProcurementStatisticsProperties(serviceKey = SERVICE_KEY, pageSize = 1, maxPages = 2, maxRows = 2))
        server.enqueue(jsonResponse(successEnvelope(2, systemItem("나라장터", "1", "10"))))
        server.enqueue(jsonResponse(successEnvelope(2, aggregateItem())))

        val result = adapter.findConstructionPerformance(query())

        assertThat(result).isInstanceOf(PublicProcurementPerformanceResult.Found::class.java)
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `no data와 다른 응답 업체번호를 구분한다`() {
        server.enqueue(jsonResponse(successEnvelope(0, "[]")))
        assertThat(adapter.findConstructionPerformance(query())).isInstanceOf(PublicProcurementPerformanceResult.NoData::class.java)

        server.enqueue(jsonResponse(successEnvelope(1, aggregateItem("9999999999"))))
        assertThat(adapter.findConstructionPerformance(query()))
            .isInstanceOf(PublicProcurementPerformanceResult.IdentityMismatch::class.java)
    }

    @Test
    fun `HTTP와 공식 transient code를 retryable category로 분류한다`() {
        server.enqueue(MockResponse().setResponseCode(429).setBody("sensitive body"))
        val rateLimited = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
        assertThat(rateLimited.category).isEqualTo(PublicProcurementStatisticsFailureCategory.TRANSIENT_RATE_LIMITED)

        server.enqueue(jsonResponse(errorEnvelope("05", "sensitive message")))
        val timeout = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
        assertThat(timeout.category).isEqualTo(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)
        assertThat(timeout.toString()).doesNotContain(BUSINESS_NUMBER, SERVICE_KEY, "sensitive")

        listOf("01", "02", "22", "23").forEach { code ->
            server.enqueue(jsonResponse(errorEnvelope(code, "hidden")))
            val failure = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
            assertThat(failure.category.retryable).isTrue()
        }
    }

    @Test
    fun `row numeric와 body bounds 위반은 permanent이고 원문을 노출하지 않는다`() {
        server.enqueue(jsonResponse(successEnvelope(201, aggregateItem())))
        val rows = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
        assertThat(rows.category).isEqualTo(PublicProcurementStatisticsFailureCategory.BOUNDS_EXCEEDED)

        server.enqueue(jsonResponse(successEnvelope(1, systemItem("전체", "1", "1,000"))))
        val numeric = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
        assertThat(numeric.category).isEqualTo(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)
        assertThat(numeric.toString()).doesNotContain("1,000", BUSINESS_NUMBER, SERVICE_KEY)

        adapter = adapter(PublicProcurementStatisticsProperties(serviceKey = SERVICE_KEY, maxResponseBytes = 1024))
        server.enqueue(jsonResponse(" ".repeat(1025)))
        val bytes = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure
        assertThat(bytes.category).isEqualTo(PublicProcurementStatisticsFailureCategory.BOUNDS_EXCEEDED)
    }

    @Test
    fun findConstructionPerformance_readTimeout_returnsTransientUnavailable() {
        val properties =
            PublicProcurementStatisticsProperties(
                serviceKey = SERVICE_KEY,
                connectTimeout = Duration.ofMillis(100),
                readTimeout = Duration.ofMillis(100),
            )
        adapter = adapter(properties)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        val result = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure

        assertThat(result.category).isEqualTo(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)
        assertThat(result.toString()).doesNotContain(BUSINESS_NUMBER, SERVICE_KEY)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun findConstructionPerformance_httpServerFailure_returnsTransientUnavailable() {
        server.enqueue(MockResponse().setResponseCode(503).setBody("sensitive server failure"))

        val result = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure

        assertThat(result.category).isEqualTo(PublicProcurementStatisticsFailureCategory.TRANSIENT_UNAVAILABLE)
        assertThat(result.toString()).doesNotContain(BUSINESS_NUMBER, SERVICE_KEY, "sensitive")
    }

    @Test
    fun findConstructionPerformance_httpClientFailure_returnsPermanentResponse() {
        server.enqueue(MockResponse().setResponseCode(403).setBody("sensitive key failure"))

        val result = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure

        assertThat(result.category).isEqualTo(PublicProcurementStatisticsFailureCategory.PERMANENT_RESPONSE)
        assertThat(result.toString()).doesNotContain(BUSINESS_NUMBER, SERVICE_KEY, "sensitive")
    }

    @Test
    fun findConstructionPerformance_unconfiguredServiceKey_skipsHttpCall() {
        adapter = adapter(PublicProcurementStatisticsProperties())

        val result = adapter.findConstructionPerformance(query()) as PublicProcurementPerformanceResult.ProviderFailure

        assertThat(result.category).isEqualTo(PublicProcurementStatisticsFailureCategory.PERMANENT_CONFIGURATION)
        assertThat(server.requestCount).isZero()
    }

    private fun query() =
        PublicProcurementPerformanceQuery(
            CompanyProfileEnrichmentTargetBusinessNumber(BUSINESS_NUMBER),
            YearMonth.of(2026, 1),
            YearMonth.of(2026, 8),
        )

    private fun successEnvelope(
        totalCount: Int,
        items: String,
    ) = """
        {"response":{"header":{"resultCode":"00","resultMsg":"정상"},
        "body":{"totalCount":$totalCount,"items":$items}}}
        """.trimIndent()

    private fun errorEnvelope(
        code: String,
        message: String,
    ) = """{"nkoneps.com.response.ResponseError":{"header":{"resultCode":"$code","resultMsg":"$message"}}}"""

    private fun aggregateItem(businessNumber: String = BUSINESS_NUMBER) = systemItem("전체", "12", "1234567890", businessNumber)

    private fun systemItem(
        systemName: String,
        count: String,
        amount: String,
        businessNumber: String = BUSINESS_NUMBER,
    ) = """
        [{"corpUntyNo":"$businessNumber","linkSystmNm":"$systemName",
          "cnstwkArsltNum":"$count","cnstwkArsltAmt":"$amount"}]
        """.trimIndent()

    private fun jsonResponse(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun adapter(properties: PublicProcurementStatisticsProperties) =
        PublicProcurementStatisticsHttpAdapter(
            RestClient
                .builder()
                .baseUrl(server.url("/").toString().trimEnd('/'))
                .requestFactory(
                    SimpleClientHttpRequestFactory().apply {
                        setConnectTimeout(properties.connectTimeout)
                        setReadTimeout(properties.readTimeout)
                    },
                ).build(),
            properties,
            JsonMapper.builder().build(),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )

    private companion object {
        const val SERVICE_KEY = "public+data/test=key"
        const val BUSINESS_NUMBER = "1234567891"
        val NOW: Instant = Instant.parse("2026-08-15T01:02:03Z")
    }
}
