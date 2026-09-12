package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidnoticelist.BidNoticeListSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.SourceCollectionMode
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post as postRequest

@WebMvcTest(
    BidNoticeListSourcePayloadController::class,
    properties = ["mate.internal-api.ingestion-token=mat225-ingress-test-only", "mate.internal-api.token-required=true"],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeListSourcePayloadControllerTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeListSourcePayloadIngestionUseCase

    @DisplayName("신규 payload 요청은 201 Created와 duplicate=false를 반환한다")
    @Test
    fun ingest_newPayload_returnsCreated() {
        var capturedCommand: BidNoticeListSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            createResult(duplicate = false)
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.id").value(101))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.status").value("RECEIVED"))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)

        assertThat(command.source).isEqualTo("NARA")
        assertThat(command.operation).isEqualTo(NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK)
        assertThat(command.collectionMode).isEqualTo(SourceCollectionMode.INCREMENTAL)
        assertThat(command.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(command.requestParams).isEqualTo(jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""))
        assertThat(command.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-06-18T03:00:00+09:00"))
    }

    @DisplayName("공사·물품·용역 원문 요청은 별도 업종 필드 없이 operation을 그대로 전달한다")
    @ParameterizedTest
    @EnumSource(NaraSourceOperation::class)
    fun ingest_allBidNoticeOperations_passesOperationToUseCase(operation: NaraSourceOperation) {
        var capturedCommand: BidNoticeListSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            createResult(duplicate = false)
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(operation = operation)),
            ).andExpect(status().isCreated)

        assertThat(requireNotNull(capturedCommand).operation).isEqualTo(operation)
    }

    @DisplayName("중복 payload 요청은 200 OK와 duplicate=true를 반환한다")
    @Test
    fun ingest_duplicatePayload_returnsOk() {
        `when`(useCase.ingest(anyCommand()))
            .thenReturn(createResult(duplicate = true))

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.duplicate").value(true))
    }

    @DisplayName("blank source는 400 Bad Request를 반환한다")
    @Test
    fun ingest_blankSource_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(source = "   ")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value(INVALID_INPUT_MESSAGE))
    }

    @DisplayName("NARA가 아닌 source는 400 Bad Request를 반환한다")
    @Test
    fun ingest_unsupportedSource_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(source = "OTHER")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value(INVALID_INPUT_MESSAGE))
    }

    @DisplayName("requestKey가 200자를 넘으면 400 Bad Request를 반환한다")
    @Test
    fun ingest_tooLongRequestKey_returnsBadRequest() {
        val longRequestKey = "R".repeat(201)

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace(REQUEST_KEY, longRequestKey)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value(INVALID_INPUT_MESSAGE))
    }

    @DisplayName("requestParams가 JSON 객체가 아니면 400 Bad Request를 반환한다")
    @Test
    fun ingest_nonObjectRequestParams_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestParams = "[]")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value(INVALID_INPUT_MESSAGE))
    }

    @DisplayName("payloadJson이 JSON 객체가 아니면 400 Bad Request를 반환한다")
    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw-payload\""])
    fun ingest_nonObjectPayloadJson_returnsBadRequest(payloadJson: String) {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(payloadJson = payloadJson)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
            .andExpect(jsonPath("$.message").value(INVALID_INPUT_MESSAGE))
    }

    @DisplayName("깨진 JSON body는 400 Bad Request를 반환한다")
    @Test
    fun ingest_malformedJson_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"source": "NARA""""),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @DisplayName("지원하지 않는 enum 값은 400 Bad Request를 반환한다")
    @Test
    fun ingest_invalidEnum_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace("GET_BID_PBLANC_LIST_INFO_CNSTWK", "UNKNOWN_OPERATION")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @DisplayName("필수 필드가 누락되면 400 Bad Request를 반환한다")
    @Test
    fun ingest_missingRequiredField_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson().replace(""""source": "NARA",""", "")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @Test
    fun ingest_rangeOwner_preservesLongStringsAndExistingNumericRunId() {
        var captured: BidNoticeListSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            createResult(false)
        }.`when`(useCase).ingest(anyCommand())
        mockMvc
            .perform(post("/internal/v1/nara/source-payloads").contentType(MediaType.APPLICATION_JSON).content(ownerJson()))
            .andExpect(status().isCreated)
        val owner = requireNotNull(captured?.rangeOwnership)
        assertThat(owner.attemptId).isEqualTo(Long.MAX_VALUE)
        assertThat(owner.generation).isEqualTo(9_007_199_254_740_993L)
        assertThat(owner.runId).isEqualTo(101L)
        assertThat(owner.claimKey.toString()).isEqualTo(OWNER_KEY)
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "01", "-1", "+1", " 1", "1.0", "9223372036854775808"])
    fun ingest_invalidOwnerDecimal_returnsNrc001(value: String) {
        for (field in listOf("attemptId", "generation")) {
            mockMvc
                .perform(
                    post("/internal/v1/nara/source-payloads")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ownerJson().replace(if (field == "attemptId") Long.MAX_VALUE.toString() else "9007199254740993", value)),
                ).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("NRC001"))
        }
        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["1", "true", "null", "{}", "[]"])
    fun ingest_nonStringOwner_returnsFrameworkC001(token: String) {
        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(ownerJson().replace("\"${Long.MAX_VALUE}\"", token)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
        verifyNoInteractions(useCase)
    }

    @Test
    fun ingest_missingRunOrMalformedOwnerUuid_returnsNrc001() {
        for (body in listOf(ownerJson().replace("\"collectionRunId\":101,", ""), ownerJson().replace(OWNER_KEY, "1-1-1-1-1"))) {
            mockMvc
                .perform(post("/internal/v1/nara/source-payloads").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("NRC001"))
        }
        verifyNoInteractions(useCase)
    }

    @Test
    fun ingest_rangeFenceError_preservesSafeConflictCode() {
        `when`(useCase.ingest(anyCommand())).thenThrow(MateException(NaraRangeCollectionErrorCode.WRITE_FENCED))
        mockMvc
            .perform(post("/internal/v1/nara/source-payloads").contentType(MediaType.APPLICATION_JSON).content(ownerJson()))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("NRC015"))
    }

    @Test
    fun ingest_withoutInternalToken_isUnauthorized() {
        mockMvc
            .perform(postRequest("/internal/v1/nara/source-payloads").contentType(MediaType.APPLICATION_JSON).content(ownerJson()))
            .andExpect(status().isUnauthorized)
        verifyNoInteractions(useCase)
    }

    private fun post(path: String) = postRequest(path).header("Authorization", "Bearer mat225-ingress-test-only")

    private fun ownerJson(): String =
        validRequestJson().dropLast(1) +
            """, "collectionRunId":101,"collectionOperation":"BID_NOTICE_LIST",
        "rangeOwnership":{"attemptId":"${Long.MAX_VALUE}","claimKey":"$OWNER_KEY","generation":"9007199254740993"}}"""

    private fun createResult(duplicate: Boolean): BidNoticeListSourcePayloadIngestResult =
        BidNoticeListSourcePayloadIngestResult(
            id = 101L,
            requestKey = REQUEST_KEY,
            status = NaraSourcePayloadJobStatus.RECEIVED,
            duplicate = duplicate,
        )

    private fun anyCommand(): BidNoticeListSourcePayloadIngestCommand =
        any(BidNoticeListSourcePayloadIngestCommand::class.java) ?: createCommand()

    private fun createCommand(): BidNoticeListSourcePayloadIngestCommand =
        BidNoticeListSourcePayloadIngestCommand(
            source = "NARA",
            operation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
            collectionMode = SourceCollectionMode.INCREMENTAL,
            requestKey = REQUEST_KEY,
            requestParams = jsonMapper.readTree("""{"pageNo":1}"""),
            payloadJson = jsonMapper.readTree("""{"response":{}}"""),
            fetchedAt = OffsetDateTime.parse("2026-06-18T03:00:00+09:00"),
        )

    private fun validRequestJson(
        source: String = "NARA",
        operation: NaraSourceOperation = NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
        requestParams: String = """{"pageNo": 1, "numOfRows": 100}""",
        payloadJson: String = """{"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}}""",
    ): String =
        """
        {
          "source": "$source",
          "operation": "${operation.name}",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$REQUEST_KEY",
          "requestParams": $requestParams,
          "payloadJson": $payloadJson,
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()

    companion object {
        private const val INVALID_INPUT_MESSAGE = "잘못된 입력값입니다."
        private const val OWNER_KEY = "469c8759-dbbd-5c3c-8043-42c6030486f6"
        private const val REQUEST_KEY =
            "NARA:GET_BID_PBLANC_LIST_INFO_CNSTWK:div=1:from=202606131000:to=202606131029:page=1:rows=100"
    }
}
