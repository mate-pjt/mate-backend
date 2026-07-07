package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.licenselimit.BidNoticeLicenseLimitSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeLicenseLimitSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@WebMvcTest(BidNoticeLicenseLimitSourcePayloadController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeLicenseLimitSourcePayloadControllerTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeLicenseLimitSourcePayloadIngestionUseCase

    @Test
    @DisplayName("정상 면허제한 ingest 요청은 CommonResponse와 처리 count를 반환한다")
    fun ingest_validRequest_returnsOkAndMapsCommand() {
        var capturedCommand: BidNoticeLicenseLimitSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.sourcePayloadId").value(10))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.status").value("PROCESSED"))
            .andExpect(jsonPath("$.data.receivedItemCount").value(2))
            .andExpect(jsonPath("$.data.succeededItemCount").value(2))
            .andExpect(jsonPath("$.data.failedItemCount").value(0))
            .andExpect(jsonPath("$.data.normalizedGroupCount").value(1))
            .andExpect(jsonPath("$.data.normalizedRequirementCount").value(2))
            .andExpect(jsonPath("$.data.normalizedAllowedIndustryCount").value(1))
            .andExpect(jsonPath("$.data.indexedIndustryCount").value(2))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)
        assertThat(command.source).isEqualTo("NARA")
        assertThat(command.operation).isEqualTo("getBidPblancListInfoLicenseLimit")
        assertThat(command.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(command.bidNtceNo).isEqualTo(BID_NTCE_NO)
        assertThat(command.bidNtceOrd).isEqualTo(BID_NTCE_ORD)
        assertThat(command.requestScope).isEqualTo(BidNoticeLicenseLimitRequestScope.BID_NOTICE)
        assertThat(command.requestParams).isEqualTo(jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""))
        assertThat(command.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-07-05T10:30:00+09:00"))
    }

    @Test
    @DisplayName("WINDOW 면허제한 ingest 요청은 공고번호 없이 수집 실행 정보를 command로 전달한다")
    fun ingest_windowRequest_mapsCollectionRunCommand() {
        var capturedCommand: BidNoticeLicenseLimitSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        validRequestJson(
                            bidNtceNo = null,
                            bidNtceOrd = null,
                            requestScope = "WINDOW",
                            collectionRunId = 101,
                            collectionOperation = "LICENSE_LIMIT",
                        ),
                    ),
            ).andExpect(status().isOk)

        val command = requireNotNull(capturedCommand)
        assertThat(command.bidNtceNo).isNull()
        assertThat(command.bidNtceOrd).isNull()
        assertThat(command.requestScope).isEqualTo(BidNoticeLicenseLimitRequestScope.WINDOW)
        assertThat(command.collectionRunId).isEqualTo(101)
        assertThat(command.collectionOperation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
    }

    @Test
    @DisplayName("NARA가 아닌 source는 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    fun ingest_unsupportedSource_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(source = "OTHER")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 operation은 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    fun ingest_unsupportedOperation_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(operation = "unknown")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw\""])
    @DisplayName("requestParams가 JSON 객체가 아니면 400 Bad Request를 반환한다")
    fun ingest_nonObjectRequestParams_returnsBadRequest(requestParams: String) {
        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestParams = requestParams)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw\""])
    @DisplayName("payloadJson이 JSON 객체가 아니면 400 Bad Request를 반환한다")
    fun ingest_nonObjectPayloadJson_returnsBadRequest(payloadJson: String) {
        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(payloadJson = payloadJson)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("fetchedAt이 없으면 400 Bad Request를 반환하고 use case를 호출하지 않는다")
    fun ingest_missingFetchedAt_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(fetchedAt = null)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun result(): BidNoticeLicenseLimitSourcePayloadIngestResult =
        BidNoticeLicenseLimitSourcePayloadIngestResult(
            sourcePayloadId = 10,
            requestKey = REQUEST_KEY,
            status = BidNoticeLicenseLimitSourcePayloadStatus.PROCESSED,
            receivedItemCount = 2,
            succeededItemCount = 2,
            failedItemCount = 0,
            normalizedGroupCount = 1,
            normalizedRequirementCount = 2,
            normalizedAllowedIndustryCount = 1,
            indexedIndustryCount = 2,
            duplicate = false,
        )

    private fun validRequestJson(
        source: String = "NARA",
        operation: String = "getBidPblancListInfoLicenseLimit",
        bidNtceNo: String? = BID_NTCE_NO,
        bidNtceOrd: String? = BID_NTCE_ORD,
        requestParams: String = """{"pageNo":1,"numOfRows":100}""",
        payloadJson: String = """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[]}}}}""",
        fetchedAt: String? = "2026-07-05T10:30:00+09:00",
        requestScope: String? = null,
        collectionRunId: Long? = null,
        collectionOperation: String? = null,
    ): String =
        """
        {
          "source": "$source",
          "operation": "$operation",
          "requestKey": "$REQUEST_KEY",
          "requestParams": $requestParams,
          "payloadJson": $payloadJson
          ${bidNtceNo?.let { ""","bidNtceNo": "$it"""" } ?: ""}
          ${bidNtceOrd?.let { ""","bidNtceOrd": "$it"""" } ?: ""}
          ${fetchedAt?.let { ""","fetchedAt": "$it"""" } ?: ""}
          ${requestScope?.let { ""","requestScope": "$it"""" } ?: ""}
          ${collectionRunId?.let { ""","collectionRunId": $it""" } ?: ""}
          ${collectionOperation?.let { ""","collectionOperation": "$it"""" } ?: ""}
        }
        """.trimIndent()

    @Suppress("UNCHECKED_CAST")
    private fun anyCommand(): BidNoticeLicenseLimitSourcePayloadIngestCommand =
        any(BidNoticeLicenseLimitSourcePayloadIngestCommand::class.java) ?: commandPlaceholder()

    private fun commandPlaceholder(): BidNoticeLicenseLimitSourcePayloadIngestCommand =
        BidNoticeLicenseLimitSourcePayloadIngestCommand(
            source = "NARA",
            operation = "getBidPblancListInfoLicenseLimit",
            requestKey = REQUEST_KEY,
            bidNtceNo = BID_NTCE_NO,
            bidNtceOrd = BID_NTCE_ORD,
            requestParams = jsonMapper.readTree("{}"),
            payloadJson = jsonMapper.readTree("{}"),
            fetchedAt = OffsetDateTime.parse("2026-07-05T10:30:00+09:00"),
        )

    private companion object {
        private const val REQUEST_KEY = "nara-license-limit:2026-07-05:1"
        private const val BID_NTCE_NO = "20260700001"
        private const val BID_NTCE_ORD = "00"
    }
}
