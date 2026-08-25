package kr.co.mate.mate_api.adapter.out.http.nara.company

import kr.co.mate.mate_api.application.port.out.businessverification.NaraCompanyLookupResult
import kr.co.mate.mate_api.application.port.out.businessverification.OfficialBusinessVerificationException
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraCompanyBasicInformationLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryLookupResult
import kr.co.mate.mate_api.application.port.out.companyprofile.NaraRegisteredIndustryProviderFailureCategory
import kr.co.mate.mate_api.domain.businessverification.BusinessVerificationFailureCategory
import kr.co.mate.mate_api.global.config.properties.BusinessVerificationNaraProperties
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class NaraCompanyInformationHttpAdapterTest {
    private lateinit var server: MockWebServer
    private lateinit var adapter: NaraCompanyInformationHttpAdapter

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        adapter = adapter(BusinessVerificationNaraProperties(serviceKey = SERVICE_KEY))
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `가입 기본정보 조회는 업종 API 없이 회사 확인값만 반환한다`() {
        server.enqueue(jsonResponse(basicResponse()))

        val result = adapter.findBasicByBusinessNumber(BUSINESS_NUMBER) as NaraCompanyBasicInformationLookupResult.Found

        assertThat(result.companyName).isEqualTo("(주)테스트건설")
        assertThat(result.representativeName).isEqualTo("테스트대표")
        assertThat(result.baseAddress).isEqualTo("서울특별시 테스트구 샘플로")
        assertThat(result.checkedAt.toInstant()).isEqualTo(NOW)
        assertThat(server.takeRequest().path).startsWith("/getPrcrmntCorpBasicInfo02?")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `기본정보와 업종은 서로 다른 조회구분으로 조합하고 빈 업종명을 보존한다`() {
        server.enqueue(jsonResponse(basicResponse()))
        server.enqueue(jsonResponse(industryResponse()))

        val result = adapter.findByBusinessNumber("1234567891") as NaraCompanyLookupResult.Registered

        assertThat(result.companyName).isEqualTo("(주)테스트건설")
        assertThat(result.representativeName).isEqualTo("테스트대표")
        assertThat(result.industries).hasSize(2)
        assertThat(result.industries[0].code).isEqualTo("1440")
        assertThat(result.industries[0].sourceName).isNull()
        assertThat(result.industries[0].representative).isTrue()
        assertThat(result.industries[1].sourceName).isEqualTo("금속창호ㆍ지붕건축물조립공사업")

        val basicRequest = server.takeRequest()
        val industryRequest = server.takeRequest()
        assertThat(basicRequest.path)
            .startsWith("/getPrcrmntCorpBasicInfo02?")
            .contains("inqryDiv=3", "bizno=1234567891", "serviceKey=public%2Bdata%2Ftest%3Dkey")
        assertThat(industryRequest.path)
            .startsWith("/getPrcrmntCorpIndstrytyInfo02?")
            .contains("inqryDiv=1", "bizno=1234567891", "serviceKey=public%2Bdata%2Ftest%3Dkey")
    }

    @Test
    fun `나라장터 미등록은 업종을 호출하지 않는 정상 결과다`() {
        server.enqueue(jsonResponse(envelope(0, "[]")))

        val result = adapter.findByBusinessNumber("1234567891")

        assertThat(result).isEqualTo(NaraCompanyLookupResult.NotRegistered(result.checkedAt))
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `MAT-77 업종 전용 조회는 basic 호출 없이 exact duplicate와 원래 순서를 보존한다`() {
        server.enqueue(
            jsonResponse(
                envelope(
                    3,
                    """
                    [
                      {"bizno":"$BUSINESS_NUMBER","indstrytyCd":"1440","indstrytyNm":"토목공사업","rprsntIndstrytyYn":"Y"},
                      {"bizno":"$BUSINESS_NUMBER","indstrytyCd":"1440","indstrytyNm":"토목공사업","rprsntIndstrytyYn":"Y"},
                      {"bizno":"$BUSINESS_NUMBER","indstrytyCd":"4991","indstrytyNm":"","rprsntIndstrytyYn":"N"}
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        val result = adapter.findAllByBusinessNumber(BUSINESS_NUMBER) as NaraRegisteredIndustryLookupResult.Found

        assertThat(result.rows.map { it.registrationOrder }).containsExactly(1, 2, 3)
        assertThat(result.rows.map { it.code }).containsExactly("1440", "1440", "4991")
        assertThat(result.rows.last().sourceName).isNull()
        assertThat(server.takeRequest().path).startsWith("/getPrcrmntCorpIndstrytyInfo02?")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `기존 full-company lookup은 duplicate code를 계속 invalid response로 거부한다`() {
        server.enqueue(jsonResponse(basicResponse()))
        server.enqueue(
            jsonResponse(
                envelope(
                    2,
                    """
                    [
                      {"bizno":"$BUSINESS_NUMBER","indstrytyCd":"1440","indstrytyNm":"토목공사업","rprsntIndstrytyYn":"Y"},
                      {"bizno":"$BUSINESS_NUMBER","indstrytyCd":"1440","indstrytyNm":"토목공사업","rprsntIndstrytyYn":"Y"}
                    ]
                    """.trimIndent(),
                ),
            ),
        )

        assertInvalidResponse("legacy duplicate code")
    }

    @Test
    fun `업종 전용 조회는 no data identity mismatch provider failure와 bounds를 안전하게 구분한다`() {
        server.enqueue(jsonResponse(envelope(0, "[]")))
        assertThat(adapter.findAllByBusinessNumber(BUSINESS_NUMBER))
            .isInstanceOf(NaraRegisteredIndustryLookupResult.NoData::class.java)

        server.enqueue(jsonResponse(envelope(1, industryItem("9999999999", "4991"))))
        assertThat(adapter.findAllByBusinessNumber(BUSINESS_NUMBER))
            .isInstanceOf(NaraRegisteredIndustryLookupResult.IdentityMismatch::class.java)

        server.enqueue(MockResponse().setResponseCode(503).setBody("sensitive upstream body"))
        val unavailable = adapter.findAllByBusinessNumber(BUSINESS_NUMBER) as NaraRegisteredIndustryLookupResult.ProviderFailure
        assertThat(unavailable.category).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.TRANSIENT_UNAVAILABLE)

        adapter = adapter(BusinessVerificationNaraProperties(serviceKey = SERVICE_KEY, pageSize = 1, maxPages = 2))
        server.enqueue(jsonResponse(envelope(3, industryItem(BUSINESS_NUMBER, "4991"))))
        val bounded = adapter.findAllByBusinessNumber(BUSINESS_NUMBER) as NaraRegisteredIndustryLookupResult.ProviderFailure
        assertThat(bounded.category).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED)
        assertThat(bounded.toString()).doesNotContain(BUSINESS_NUMBER, SERVICE_KEY)

        adapter = adapter(BusinessVerificationNaraProperties(serviceKey = SERVICE_KEY, pageSize = 1000, maxPages = 3))
        server.enqueue(jsonResponse(envelope(2001, industryItem(BUSINESS_NUMBER, "4991"))))
        val rowBound = adapter.findAllByBusinessNumber(BUSINESS_NUMBER) as NaraRegisteredIndustryLookupResult.ProviderFailure
        assertThat(rowBound.category).isEqualTo(NaraRegisteredIndustryProviderFailureCategory.BOUNDS_EXCEEDED)
        assertThat(server.requestCount).isEqualTo(5)
    }

    @Test
    fun `오류 envelope는 원문 없이 rate limit category로 분류한다`() {
        server.enqueue(
            jsonResponse(
                """{"nkoneps.com.response.ResponseError":{"header":{"resultCode":"23","resultMsg":"limit"}}}""",
            ),
        )

        assertThatThrownBy { adapter.findByBusinessNumber("1234567891") }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NARA_RATE_LIMITED)
                assertThat(it.message).doesNotContain(SERVICE_KEY, "1234567891")
            }
    }

    @Test
    fun `업종 2페이지의 total과 item identity 불일치는 invalid response다`() {
        adapter = adapter(BusinessVerificationNaraProperties(serviceKey = SERVICE_KEY, pageSize = 1))
        val invalidSecondPages =
            listOf(
                "changed totalCount" to envelope(3, industryItem(BUSINESS_NUMBER, "4991")),
                "missing item" to envelope(2, "[]"),
                "business number mismatch" to envelope(2, industryItem("9999999999", "4991")),
                "invalid industry code" to envelope(2, industryItem(BUSINESS_NUMBER, "49X1")),
            )

        invalidSecondPages.forEach { (scenario, secondPage) ->
            server.enqueue(jsonResponse(basicResponse()))
            server.enqueue(jsonResponse(envelope(2, industryItem(BUSINESS_NUMBER, "1440"))))
            server.enqueue(jsonResponse(secondPage))

            assertInvalidResponse(scenario)
        }
    }

    @Test
    fun `빈 body와 잘린 JSON은 민감값 없는 invalid response다`() {
        listOf("empty body" to "", "truncated JSON" to "{\"response\":").forEach { (scenario, responseBody) ->
            server.enqueue(jsonResponse(responseBody))

            assertInvalidResponse(scenario)
        }
    }

    @Test
    fun `HTTP rate limit과 일시 장애와 계약 오류는 서로 다른 안전한 category다`() {
        listOf(
            429 to BusinessVerificationFailureCategory.NARA_RATE_LIMITED,
            503 to BusinessVerificationFailureCategory.NARA_UNAVAILABLE,
            400 to BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE,
        ).forEach { (status, expectedCategory) ->
            server.enqueue(MockResponse().setResponseCode(status).setBody("sensitive upstream body"))

            assertThatThrownBy { adapter.findByBusinessNumber(BUSINESS_NUMBER) }
                .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                    assertThat(it.failureCategory).isEqualTo(expectedCategory)
                    assertThat(it.message).doesNotContain("sensitive upstream body", SERVICE_KEY, BUSINESS_NUMBER)
                }
        }
    }

    @Test
    fun `설정되지 않은 key와 잘못된 사업자번호는 외부 요청 전에 거부한다`() {
        adapter = adapter(BusinessVerificationNaraProperties())

        assertThatThrownBy { adapter.findByBusinessNumber(BUSINESS_NUMBER) }
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NARA_UNAVAILABLE)
            }
        assertThatThrownBy { adapter.findByBusinessNumber("123-45-67891") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(server.requestCount).isZero()
    }

    private fun basicResponse(): String =
        envelope(
            1,
            """
            [{
              "bizno":"1234567891","corpNm":"(주)테스트건설","ceoNm":"테스트대표",
              "adrs":"서울특별시 테스트구 샘플로","dtlAdrs":"101-1 (테스트동)101호","telNo":"02-1111-2222"
            }]
            """.trimIndent(),
        )

    private fun industryResponse(): String =
        envelope(
            2,
            """
            [
              {"bizno":"1234567891","indstrytyCd":"1440","indstrytyNm":"","rprsntIndstrytyYn":"Y"},
              {"bizno":"1234567891","indstrytyCd":"4991","indstrytyNm":"금속창호ㆍ지붕건축물조립공사업","rprsntIndstrytyYn":"N"}
            ]
            """.trimIndent(),
        )

    private fun industryItem(
        businessNumber: String,
        industryCode: String,
    ): String =
        """
        [{"bizno":"$businessNumber","indstrytyCd":"$industryCode","indstrytyNm":"업종","rprsntIndstrytyYn":"N"}]
        """.trimIndent()

    private fun envelope(
        totalCount: Int,
        items: String,
    ): String =
        """
        {"response":{"header":{"resultCode":"00","resultMsg":"정상"},
        "body":{"numOfRows":100,"pageNo":1,"totalCount":$totalCount,"items":$items}}}
        """.trimIndent()

    private fun jsonResponse(body: String): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun adapter(properties: BusinessVerificationNaraProperties) =
        NaraCompanyInformationHttpAdapter(
            RestClient
                .builder()
                .baseUrl(server.url("/").toString().trimEnd('/'))
                .requestFactory(SimpleClientHttpRequestFactory())
                .build(),
            properties,
            JsonMapper.builder().build(),
            Clock.fixed(NOW, ZoneOffset.UTC),
        )

    private fun assertInvalidResponse(scenario: String) {
        assertThatThrownBy { adapter.findByBusinessNumber(BUSINESS_NUMBER) }
            .describedAs(scenario)
            .isInstanceOfSatisfying(OfficialBusinessVerificationException::class.java) {
                assertThat(it.failureCategory).isEqualTo(BusinessVerificationFailureCategory.NARA_INVALID_RESPONSE)
                assertThat(it.message).doesNotContain(SERVICE_KEY, BUSINESS_NUMBER)
            }
    }

    private companion object {
        const val SERVICE_KEY = "public+data/test=key"
        const val BUSINESS_NUMBER = "1234567891"
        val NOW: Instant = Instant.parse("2026-08-13T01:02:03Z")
    }
}
