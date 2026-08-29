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
import java.time.LocalDate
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
                MateAiCompanyDocumentOcrResponseInterpreter(JsonMapper.builder().build()),
            )
    }

    @AfterEach
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    @Test
    fun `성공 응답은 identity와 안전한 필드 계약을 검증해 변환한다`() {
        server.enqueue(jsonResponse(successResponse()))

        val outcome = client.execute(command())

        assertThat(outcome).isInstanceOf(CompanyDocumentOcrExecutionOutcome.Succeeded::class.java)
        val success = outcome as CompanyDocumentOcrExecutionOutcome.Succeeded
        assertThat(success.fields.businessNumber.value).isEqualTo("1000000009")
        assertThat(success.fields.companyName.normalizedValue).isEqualTo("주식회사 테스트")
        assertThat(success.fields.representativeName.value).isEqualTo("테스트")
        assertThat(success.fields.businessAddress.normalizedValue).isEqualTo("서울특별시 중구 세종대로 110")
        assertThat(success.fields.issueDate.value).isEqualTo(LocalDate.of(2026, 8, 20))
        assertThat(success.resultDigest).isEqualTo(RESULT_DIGEST)
        assertThat(success.toString()).doesNotContain("1000000009", "테스트", RESULT_DIGEST, DOWNLOAD_URL, SHA256)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/internal/v1/ocr-jobs/$JOB_ID/executions")
        assertThat(request.getHeader("X-Mate-Internal-Token")).isEqualTo(INTERNAL_TOKEN)
        assertThat(request.body.readUtf8())
            .contains(DOWNLOAD_URL, SHA256, "\"attempt\":1", "\"documentType\":\"BUSINESS_REGISTRATION_CERTIFICATE\"")
    }

    @Test
    fun `MAT-141 Unicode 대표자명과 Python scientific confidence digest를 수용한다`() {
        server.enqueue(jsonResponse(scientificConfidenceSuccessResponse()))

        val success = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Succeeded

        assertThat(success.fields.representativeName.value).isEqualTo("José 王")
        assertThat(success.documentKindConfidence).isEqualByComparingTo("0.0000001")
        assertThat(success.fields.issueDate.confidence).isEqualByComparingTo("0.0000001")
        assertThat(success.resultDigest).isEqualTo(SCIENTIFIC_CONFIDENCE_DIGEST)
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
                  "modelVersion":null,"detectedDocumentKind":null,"documentKindConfidence":null,
                  "durationMs":null,"resultDigest":null,"fields":null,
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
    fun `분석 전 UNREADABLE은 부분 결과와 digest가 없는 빈 실패 형상으로 수용한다`() {
        server.enqueue(
            jsonResponse(
                """
                {
                  "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
                  "status":"FAILED","detectedContentType":null,"pageCount":null,"engine":null,"engineVersion":null,
                  "modelVersion":null,"detectedDocumentKind":null,"documentKindConfidence":null,
                  "durationMs":null,"resultDigest":null,"fields":null,
                  "failureCategory":"UNREADABLE","retryable":false
                }
                """.trimIndent(),
            ),
        )

        val failure = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(failure.category).isEqualTo(CompanyDocumentOcrFailureCategory.UNREADABLE)
        assertThat(failure.retryable).isFalse()
    }

    @Test
    fun `판독 후 UNREADABLE은 UNDETERMINED 부분 결과와 digest를 검증해 수용한다`() {
        server.enqueue(jsonResponse(contentUnreadableResponse()))

        val failure = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(failure.category).isEqualTo(CompanyDocumentOcrFailureCategory.UNREADABLE)
        assertThat(failure.retryable).isFalse()
    }

    @Test
    fun `UNREADABLE에 일부 실행 결과만 섞이면 계약 오류로 거부한다`() {
        server.enqueue(
            jsonResponse(
                """
                {
                  "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
                  "status":"FAILED","detectedContentType":"application/pdf","pageCount":null,"engine":null,
                  "engineVersion":null,"modelVersion":null,"detectedDocumentKind":null,"documentKindConfidence":null,
                  "durationMs":null,"resultDigest":null,"fields":null,
                  "failureCategory":"UNREADABLE","retryable":false
                }
                """.trimIndent(),
            ),
        )

        assertThatThrownBy { client.execute(command()) }
            .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) {
                assertThat(it.category).isEqualTo(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)
                assertThat(it.retryable).isFalse()
            }
    }

    @Test
    fun `결정적 실패는 부분 결과 digest를 검증하고 발급일 실패를 전용 의미로 축약한다`() {
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "REQUIRED_FIELD_MISSING",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = EXTRACTED_BUSINESS_NUMBER,
                    issueDate = MISSING_FIELD,
                    digest = ISSUE_DATE_MISSING_DIGEST,
                ),
            ),
        )
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "INVALID_FIELD_FORMAT",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = EXTRACTED_BUSINESS_NUMBER,
                    issueDate = INVALID_ISSUE_DATE,
                    digest = ISSUE_DATE_INVALID_DIGEST,
                ),
            ),
        )

        val missing = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed
        val invalid = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(missing.category).isEqualTo(CompanyDocumentOcrFailureCategory.ISSUE_DATE_UNAVAILABLE)
        assertThat(invalid.category).isEqualTo(CompanyDocumentOcrFailureCategory.ISSUE_DATE_UNAVAILABLE)
        assertThat(missing.retryable).isFalse()
    }

    @Test
    fun `결정적 실패는 문서 종류를 우선하고 다른 필드 누락은 기존 의미를 보존한다`() {
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "DOCUMENT_TYPE_MISMATCH",
                    documentKind = "BUSINESS_REGISTRATION_CARD",
                    businessNumber = MISSING_FIELD,
                    issueDate = MISSING_FIELD,
                    digest = DOCUMENT_MISMATCH_DIGEST,
                ),
            ),
        )
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "REQUIRED_FIELD_MISSING",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = MISSING_FIELD,
                    issueDate = EXTRACTED_ISSUE_DATE,
                    digest = BUSINESS_NUMBER_MISSING_DIGEST,
                ),
            ),
        )

        val documentFailure = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed
        val fieldFailure = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(documentFailure.category).isEqualTo(CompanyDocumentOcrFailureCategory.DOCUMENT_TYPE_MISMATCH)
        assertThat(fieldFailure.category).isEqualTo(CompanyDocumentOcrFailureCategory.REQUIRED_FIELD_MISSING)
    }

    @Test
    fun `회사명 누락과 사업장 주소 저신뢰도는 문서 재업로드 대상 실패로 보존한다`() {
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "REQUIRED_FIELD_MISSING",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = EXTRACTED_BUSINESS_NUMBER,
                    companyName = MISSING_FIELD,
                    issueDate = EXTRACTED_ISSUE_DATE,
                    digest = COMPANY_NAME_MISSING_DIGEST,
                ),
            ),
        )
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "LOW_CONFIDENCE",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = EXTRACTED_BUSINESS_NUMBER,
                    businessAddress = LOW_CONFIDENCE_BUSINESS_ADDRESS,
                    issueDate = EXTRACTED_ISSUE_DATE,
                    digest = BUSINESS_ADDRESS_LOW_CONFIDENCE_DIGEST,
                ),
            ),
        )

        val missing = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed
        val lowConfidence = client.execute(command()) as CompanyDocumentOcrExecutionOutcome.Failed

        assertThat(missing.category).isEqualTo(CompanyDocumentOcrFailureCategory.REQUIRED_FIELD_MISSING)
        assertThat(lowConfidence.category).isEqualTo(CompanyDocumentOcrFailureCategory.LOW_CONFIDENCE)
        assertThat(missing.retryable).isFalse()
        assertThat(lowConfidence.retryable).isFalse()
    }

    @Test
    fun `성공과 결정적 실패의 digest가 부분 결과와 다르면 계약 오류로 거부한다`() {
        server.enqueue(jsonResponse(successResponse().replace("20260820", "20260821")))
        server.enqueue(
            jsonResponse(
                contentFailureResponse(
                    category = "LOW_CONFIDENCE",
                    documentKind = "BUSINESS_REGISTRATION_CERTIFICATE",
                    businessNumber = EXTRACTED_BUSINESS_NUMBER,
                    issueDate = LOW_CONFIDENCE_ISSUE_DATE,
                    digest = LOW_CONFIDENCE_DIGEST,
                ).replace("20260820", "20260821"),
            ),
        )

        repeat(2) {
            assertThatThrownBy { client.execute(command()) }
                .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) { exception ->
                    assertThat(exception.category).isEqualTo(CompanyDocumentOcrFailureCategory.INVALID_RESPONSE)
                    assertThat(exception.retryable).isFalse()
                }
        }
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

    @Test
    fun `Mate AI 연결이 응답 전에 끊기면 다시 시도할 수 있는 장애로 분류한다`() {
        server.shutdown()

        assertThatThrownBy { client.execute(command()) }
            .isInstanceOfSatisfying(CompanyDocumentOcrExecutionException::class.java) {
                assertThat(it.category).isEqualTo(CompanyDocumentOcrFailureCategory.UPSTREAM_UNAVAILABLE)
                assertThat(it.retryable).isTrue()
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
          "engineVersion":"3.7.0","modelVersion":"PP-OCRv5:korean",
          "detectedDocumentKind":"BUSINESS_REGISTRATION_CERTIFICATE","documentKindConfidence":0.98,"durationMs":7312,
          "resultDigest":"$RESULT_DIGEST",
          "fields":{
            "businessNumber":{"value":"1000000009","confidence":0.98,"status":"EXTRACTED"},
            "companyName":{"value":"주식회사 테스트","confidence":0.975,"status":"EXTRACTED"},
            "representativeName":{"value":"테스트","confidence":0.97,"status":"EXTRACTED"},
            "openingDate":{"value":"20260812","confidence":0.96,"status":"EXTRACTED"},
            "businessAddress":{"value":"서울특별시 중구 세종대로 110","confidence":0.955,"status":"EXTRACTED"},
            "issueDate":{"value":"20260820","confidence":0.95,"status":"EXTRACTED"}
          },"failureCategory":null,"retryable":false
        }
        """.trimIndent()

    private fun scientificConfidenceSuccessResponse(): String =
        """
        {
          "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
          "status":"SUCCEEDED","detectedContentType":"application/pdf","pageCount":1,"engine":"paddleocr",
          "engineVersion":"3.7.0","modelVersion":"PP-OCRv5:korean",
          "detectedDocumentKind":"BUSINESS_REGISTRATION_CERTIFICATE","documentKindConfidence":1e-07,"durationMs":7312,
          "resultDigest":"$SCIENTIFIC_CONFIDENCE_DIGEST",
          "fields":{
            "businessNumber":{"value":"1000000009","confidence":1e-07,"status":"EXTRACTED"},
            "companyName":{"value":"MATE 주식회사","confidence":1e-07,"status":"EXTRACTED"},
            "representativeName":{"value":"José 王","confidence":1e-07,"status":"EXTRACTED"},
            "openingDate":{"value":"20260812","confidence":1e-07,"status":"EXTRACTED"},
            "businessAddress":{"value":"서울특별시 중구 세종대로 110","confidence":1e-07,"status":"EXTRACTED"},
            "issueDate":{"value":"20260820","confidence":1e-07,"status":"EXTRACTED"}
          },"failureCategory":null,"retryable":false
        }
        """.trimIndent()

    private fun contentFailureResponse(
        category: String,
        documentKind: String,
        businessNumber: String,
        companyName: String = EXTRACTED_COMPANY_NAME,
        businessAddress: String = EXTRACTED_BUSINESS_ADDRESS,
        issueDate: String,
        digest: String,
    ): String =
        """
        {
          "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
          "status":"FAILED","detectedContentType":"application/pdf","pageCount":1,"engine":"paddleocr",
          "engineVersion":"3.7.0","modelVersion":"PP-OCRv5:korean",
          "detectedDocumentKind":"$documentKind","documentKindConfidence":0.98,"durationMs":7312,
          "resultDigest":"$digest",
          "fields":{
            "businessNumber":$businessNumber,
            "companyName":$companyName,
            "representativeName":{"value":"테스트","confidence":0.97,"status":"EXTRACTED"},
            "openingDate":{"value":"20260812","confidence":0.96,"status":"EXTRACTED"},
            "businessAddress":$businessAddress,
            "issueDate":$issueDate
          },"failureCategory":"$category","retryable":false
        }
        """.trimIndent()

    private fun contentUnreadableResponse(): String =
        """
        {
          "ocrJobId":"$JOB_ID","documentId":"$DOCUMENT_ID","versionId":"$VERSION_ID","sha256":"$SHA256",
          "status":"FAILED","detectedContentType":"application/pdf","pageCount":1,"engine":"paddleocr",
          "engineVersion":"3.7.0","modelVersion":"PP-OCRv5:korean",
          "detectedDocumentKind":"UNDETERMINED","documentKindConfidence":null,"durationMs":7312,
          "resultDigest":"$CONTENT_UNREADABLE_DIGEST",
          "fields":{
            "businessNumber":$MISSING_FIELD,
            "companyName":$MISSING_FIELD,
            "representativeName":$MISSING_FIELD,
            "openingDate":$MISSING_FIELD,
            "businessAddress":$MISSING_FIELD,
            "issueDate":$MISSING_FIELD
          },"failureCategory":"UNREADABLE","retryable":false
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
        const val RESULT_DIGEST = "b59bcd5747503739bafd48e1a8d8c62dfeeaf4ad7cb4d7174d57fc17d15aa2bf"
        const val SCIENTIFIC_CONFIDENCE_DIGEST = "124e99942a657d93fb37d52a812432995d7046e486772b0984a264cbb649561e"
        const val DOCUMENT_MISMATCH_DIGEST = "b81f6b918edc4a62352385c5d12de57e3a788998389ccbd99448e696945f8fd3"
        const val ISSUE_DATE_MISSING_DIGEST = "5e4b16f3d0f2dd2e39584e04c66cfe62cb0c40774529d46939cc70ec0373edf2"
        const val BUSINESS_NUMBER_MISSING_DIGEST = "9e943e988cb8a1322386fc16108a5553ed09870323f4d90c1f2e12fbcc9b123f"
        const val ISSUE_DATE_INVALID_DIGEST = "1e098c8ca364d5bde0093e9b761a83ae9aa3cc899df2bda3cd3ea4318122bfd1"
        const val LOW_CONFIDENCE_DIGEST = "9e524b3f1bc315114f3966e5a3ef3104d1e7dc6a74e3fc95f9f7ee76c15e602b"
        const val CONTENT_UNREADABLE_DIGEST = "35d854a4b9d7ed5a55ae7d374d935f585906e413fb45db80e79162b5873c55da"
        const val COMPANY_NAME_MISSING_DIGEST = "1b858b77e6e81d1ca391e55cecb7ca14d3e908d8c10fa402eefa4846f3860e19"
        const val BUSINESS_ADDRESS_LOW_CONFIDENCE_DIGEST =
            "b3c09f688b108fa10c44dc731ab889d133c27e7e831ed59bce01e8782281de23"
        const val EXTRACTED_BUSINESS_NUMBER =
            "{\"value\":\"1000000009\",\"confidence\":0.98,\"status\":\"EXTRACTED\"}"
        const val EXTRACTED_COMPANY_NAME =
            "{\"value\":\"주식회사 테스트\",\"confidence\":0.975,\"status\":\"EXTRACTED\"}"
        const val EXTRACTED_BUSINESS_ADDRESS =
            "{\"value\":\"서울특별시 중구 세종대로 110\",\"confidence\":0.955,\"status\":\"EXTRACTED\"}"
        const val LOW_CONFIDENCE_BUSINESS_ADDRESS =
            "{\"value\":\"서울특별시 중구 세종대로 110\",\"confidence\":0.79,\"status\":\"LOW_CONFIDENCE\"}"
        const val EXTRACTED_ISSUE_DATE =
            "{\"value\":\"20260820\",\"confidence\":0.95,\"status\":\"EXTRACTED\"}"
        const val LOW_CONFIDENCE_ISSUE_DATE =
            "{\"value\":\"20260820\",\"confidence\":0.79,\"status\":\"LOW_CONFIDENCE\"}"
        const val INVALID_ISSUE_DATE = "{\"value\":null,\"confidence\":0.95,\"status\":\"INVALID_FORMAT\"}"
        const val MISSING_FIELD = "{\"value\":null,\"confidence\":null,\"status\":\"MISSING\"}"
        const val INTERNAL_TOKEN = "mate-test-ocr-internal-token-00001"
    }
}
