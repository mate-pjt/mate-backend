package kr.co.mate.mate_api.adapter.out.ocr.companydocument

import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionCommand
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionException
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrExecutionOutcome
import kr.co.mate.mate_api.application.port.out.companydocument.CompanyDocumentOcrFailureCategory
import kr.co.mate.mate_api.domain.companydocument.CompanyDocumentType
import kr.co.mate.mate_api.global.config.properties.CompanyDocumentOcrProperties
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
import java.net.URI
import java.time.Duration
import java.util.UUID

class FastApiCompanyDocumentOcrClientTest {
    private lateinit var server: MockWebServer
    private lateinit var properties: CompanyDocumentOcrProperties
    private lateinit var client: FastApiCompanyDocumentOcrClient

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.start()
        properties =
            CompanyDocumentOcrProperties(
                baseUrl = server.url("/").toString().let(URI::create),
                internalToken = INTERNAL_TOKEN,
            )
        val requestFactory =
            SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(Duration.ofSeconds(3))
                setReadTimeout(Duration.ofSeconds(30))
            }
        client =
            FastApiCompanyDocumentOcrClient(
                RestClient
                    .builder()
                    .baseUrl(properties.baseUrl.toString())
                    .requestFactory(requestFactory)
                    .build(),
                properties,
                JsonMapper.builder().build(),
            )
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `성공 응답은 identity와 안전한 필드 계약을 검증해 변환한다`() {
        server.enqueue(jsonResponse(successResponse()))

        val outcome = client.execute(command())

        assertThat(outcome).isInstanceOf(CompanyDocumentOcrExecutionOutcome.Succeeded::class.java)
        val success = outcome as CompanyDocumentOcrExecutionOutcome.Succeeded
        assertThat(success.fields.businessNumber.value).isEqualTo("1000000009")
        assertThat(success.fields.representativeName.value).isEqualTo("테스트")
        assertThat(success.resultDigest).isEqualTo(RESULT_DIGEST)
        assertThat(success.toString()).doesNotContain("1000000009", "테스트", RESULT_DIGEST, DOWNLOAD_URL, SHA256)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/internal/v1/ocr-jobs/$JOB_ID/executions")
        assertThat(request.getHeader("X-Mate-Internal-Token")).isEqualTo(INTERNAL_TOKEN)
        assertThat(request.body.readUtf8()).contains(DOWNLOAD_URL, SHA256, "\"attempt\":1")
    }

    @Test
    fun `응답 identity가 다르면 민감값 없는 비재시도 계약 오류로 거부한다`() {
        server.enqueue(jsonResponse(successResponse().replace(VERSION_ID.toString(), UUID.randomUUID().toString())))

        assertThatThrownBy { client.execute(command()) }
            .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) {
                assertThat(it.category).isEqualTo(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)
                assertThat(it.retryable).isFalse()
                assertThat(it.message).doesNotContain(DOWNLOAD_URL, SHA256, INTERNAL_TOKEN)
            }
    }

    @Test
    fun `FastAPI 일시 실패 category는 자동 재시도 대상으로 반환한다`() {
        server.enqueue(
            jsonResponse(
                """
                {
                  "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
                  "status":"FAILED","detectedContentType":null,"pageCount":null,"engine":null,"engineVersion":null,
                  "modelVersion":null,"durationMs":null,"resultDigest":null,"fields":null,
                  "failureCategory":"ENGINE_UNAVAILABLE","retryable":true
                }
                """.trimIndent(),
            ),
        )

        val failure = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(failure.category).isEqualTo(CompanyDocumentOcrFailureCategory.ENGINE_UNAVAILABLE)
        assertThat(failure.retryable).isTrue()
    }

    @Test
    fun `HTTP 503은 재시도하고 HTTP 401은 계약 실패로 분류한다`() {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(401))

        assertThatThrownBy { client.execute(command()) }
            .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) {
                assertThat(it.category).isEqualTo(CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE)
                assertThat(it.retryable).isTrue()
            }
        assertThatThrownBy { client.execute(command()) }
            .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) {
                assertThat(it.category).isEqualTo(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)
                assertThat(it.retryable).isFalse()
            }
    }

    private fun command() =
        CompanyDocumentOcrExecutionCommand(
            JOB_ID,
            DOCUMENT_ID,
            VERSION_ID,
            1,
            CompanyDocumentType.BUSINESS_REGISTRATION,
            DOWNLOAD_URL,
            SHA256,
            "application/pdf",
        )

    private fun successResponse(): String =
        """
        {
          "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
          "status":"SUCCEEDED","detectedContentType":"application/pdf","pageCount":1,"engine":"paddleocr",
          "engineVersion":"3.7.0","modelVersion":"PP-OCRv5:korean","durationMs":7312,
          "resultDigest":"$RESULT_DIGEST",
          "fields":{
            "businessNumber":{"value":"1000000009","confidence":0.98},
            "representativeName":{"value":"테스트","confidence":0.97},
            "openingDate":{"value":"20260812","confidence":0.96}
          },"failureCategory":null,"retryable":false
        }
        """.trimIndent()

    private fun jsonResponse(body: String): MockResponse =
        MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private companion object {
        val JOB_ID: UUID = UUID.fromString("10000000-0000-0000-0000-000000000075")
        val DOCUMENT_ID: UUID = UUID.fromString("20000000-0000-0000-0000-000000000075")
        val VERSION_ID: UUID = UUID.fromString("30000000-0000-0000-0000-000000000075")
        const val DOWNLOAD_URL = "http://minio:9000/private?X-Amz-Signature=sensitive"
        const val SHA256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        const val RESULT_DIGEST = "55347162730c5fbd39adb2c7aa2d5691eda9fc1bce263e00dcfcd41ac80f204d"
        const val INTERNAL_TOKEN = "mate-test-ocr-internal-token-00001"
    }
}
