package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.participationregion.BidNoticeParticipationRegionSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionRequestScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeParticipationRegionSourcePayloadStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doThrow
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

@WebMvcTest(BidNoticeParticipationRegionSourcePayloadController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeParticipationRegionSourcePayloadControllerTest {
    private val jsonMapper = JsonMapper.builder().build()

    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: BidNoticeParticipationRegionSourcePayloadIngestionUseCase

    @Test
    @DisplayName("정상 WINDOW 요청은 원문 JSON 저장 접수 결과와 mapping된 command를 반환한다")
    fun ingest_validWindowRequest_returnsOkAndMapsCommand() {
        var capturedCommand: BidNoticeParticipationRegionSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.sourcePayloadId").value(31))
            .andExpect(jsonPath("$.data.requestKey").value(REQUEST_KEY))
            .andExpect(jsonPath("$.data.status").value("RECEIVED"))
            .andExpect(jsonPath("$.data.receivedItemCount").value(0))
            .andExpect(jsonPath("$.data.succeededItemCount").value(0))
            .andExpect(jsonPath("$.data.failedItemCount").value(0))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)
        assertThat(command.source).isEqualTo("NARA")
        assertThat(command.operation).isEqualTo(OPERATION)
        assertThat(command.requestKey).isEqualTo(REQUEST_KEY)
        assertThat(command.bidNtceNo).isNull()
        assertThat(command.bidNtceOrd).isNull()
        assertThat(command.requestScope).isEqualTo(BidNoticeParticipationRegionRequestScope.WINDOW)
        assertThat(command.collectionRunId).isEqualTo(101)
        assertThat(command.collectionOperation).isEqualTo(NaraCollectionRunOperation.PARTICIPATION_REGION)
        assertThat(command.requestParams).isEqualTo(jsonMapper.readTree("""{"pageNo":1,"numOfRows":100}"""))
        assertThat(command.payloadJson["response"]["header"]["resultCode"].stringValue()).isEqualTo("00")
        assertThat(command.fetchedAt).isEqualTo(OffsetDateTime.parse("2026-07-10T10:30:00+09:00"))
    }

    @Test
    @DisplayName("중복 요청은 기존 저장 상태와 duplicate 값을 그대로 반환한다")
    fun ingest_duplicateRequest_returnsExistingResult() {
        doAnswer { result(duplicate = true, status = BidNoticeParticipationRegionSourcePayloadStatus.PROCESSED) }
            .`when`(useCase)
            .ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("PROCESSED"))
            .andExpect(jsonPath("$.data.duplicate").value(true))
    }

    @Test
    @DisplayName("BID_NOTICE 요청은 공고번호와 공고차수를 command로 전달한다")
    fun ingest_bidNoticeRequest_mapsNoticeKey() {
        var capturedCommand: BidNoticeParticipationRegionSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        validRequestJson(
                            requestScope = "BID_NOTICE",
                            bidNtceNo = BID_NTCE_NO,
                            bidNtceOrd = BID_NTCE_ORD,
                            collectionRunId = null,
                            collectionOperation = null,
                        ),
                    ),
            ).andExpect(status().isOk)

        val command = requireNotNull(capturedCommand)
        assertThat(command.bidNtceNo).isEqualTo(BID_NTCE_NO)
        assertThat(command.bidNtceOrd).isEqualTo(BID_NTCE_ORD)
        assertThat(command.requestScope).isEqualTo(BidNoticeParticipationRegionRequestScope.BID_NOTICE)
    }

    @Test
    @DisplayName("BID_NOTICE 요청의 공고번호와 공고차수는 앞뒤 공백을 제거해 command로 전달한다")
    fun ingest_bidNoticeRequest_trimsNoticeKey() {
        var capturedCommand: BidNoticeParticipationRegionSourcePayloadIngestCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result()
        }.`when`(useCase).ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        validRequestJson(
                            requestScope = "BID_NOTICE",
                            bidNtceNo = "  $BID_NTCE_NO  ",
                            bidNtceOrd = "  $BID_NTCE_ORD  ",
                            collectionRunId = null,
                            collectionOperation = null,
                        ),
                    ),
            ).andExpect(status().isOk)

        val command = requireNotNull(capturedCommand)
        assertThat(command.bidNtceNo).isEqualTo(BID_NTCE_NO)
        assertThat(command.bidNtceOrd).isEqualTo(BID_NTCE_ORD)
    }

    @Test
    @DisplayName("필드 간 규칙을 어긴 요청은 application 오류 계약에 따라 400을 반환한다")
    fun ingest_invalidCrossFieldRule_returnsBadRequest() {
        doThrow(MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "requestScope가 WINDOW이면 수집 실행 정보가 필요합니다."))
            .`when`(useCase)
            .ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(collectionRunId = null, collectionOperation = null)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @Test
    @DisplayName("blank requestKey는 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_blankRequestKey_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey = " ")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("NARA가 아닌 source는 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_unsupportedSource_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(source = "OTHER")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 operation은 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_unsupportedOperation_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(operation = "unknown")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("requestKey가 250자를 초과하면 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_tooLongRequestKey_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey = "R".repeat(251))),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("공고번호가 20자를 초과하면 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_tooLongBidNtceNo_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(bidNtceNo = "N".repeat(21))),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("공고차수가 10자를 초과하면 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_tooLongBidNtceOrd_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(bidNtceOrd = "0".repeat(11))),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("fetchedAt이 없으면 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_missingFetchedAt_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(fetchedAt = null)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("offset이 없는 fetchedAt은 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_fetchedAtWithoutOffset_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(fetchedAt = "2026-07-10T10:30:00")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("지원하지 않는 requestScope는 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_unknownRequestScope_returnsBadRequest() {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestScope = "UNKNOWN")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(longs = [0, -1])
    @DisplayName("collectionRunId가 양수가 아니면 400을 반환하고 use case를 호출하지 않는다")
    fun ingest_nonPositiveCollectionRunId_returnsBadRequest(collectionRunId: Long) {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(collectionRunId = collectionRunId)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("PARTICIPATION_REGION이 아닌 수집 작업은 application 오류 계약에 따라 400을 반환한다")
    fun ingest_unsupportedCollectionOperation_returnsBadRequest() {
        doThrow(MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "PARTICIPATION_REGION 작업만 허용합니다."))
            .`when`(useCase)
            .ingest(anyCommand())

        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(collectionOperation = "LICENSE_LIMIT")),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw\""])
    @DisplayName("requestParams가 JSON 객체가 아니면 400을 반환한다")
    fun ingest_nonObjectRequestParams_returnsBadRequest(requestParams: String) {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestParams = requestParams)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @ParameterizedTest
    @ValueSource(strings = ["[]", "null", "\"raw\""])
    @DisplayName("payloadJson이 JSON 객체가 아니면 400을 반환한다")
    fun ingest_nonObjectPayloadJson_returnsBadRequest(payloadJson: String) {
        mockMvc
            .perform(
                post(ENDPOINT)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(payloadJson = payloadJson)),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    private fun result(
        duplicate: Boolean = false,
        status: BidNoticeParticipationRegionSourcePayloadStatus = BidNoticeParticipationRegionSourcePayloadStatus.RECEIVED,
    ): BidNoticeParticipationRegionSourcePayloadIngestResult =
        BidNoticeParticipationRegionSourcePayloadIngestResult(
            sourcePayloadId = 31,
            requestKey = REQUEST_KEY,
            status = status,
            receivedItemCount = 0,
            succeededItemCount = 0,
            failedItemCount = 0,
            duplicate = duplicate,
        )

    private fun validRequestJson(
        source: String = "NARA",
        operation: String = OPERATION,
        requestKey: String = REQUEST_KEY,
        bidNtceNo: String? = null,
        bidNtceOrd: String? = null,
        requestParams: String = """{"pageNo":1,"numOfRows":100}""",
        payloadJson: String = """{"response":{"header":{"resultCode":"00"},"body":{"items":{"item":[]}}}}""",
        fetchedAt: String? = "2026-07-10T10:30:00+09:00",
        requestScope: String = "WINDOW",
        collectionRunId: Long? = 101,
        collectionOperation: String? = "PARTICIPATION_REGION",
    ): String =
        """
        {
          "source": "$source",
          "operation": "$operation",
          "requestKey": "$requestKey",
          "requestParams": $requestParams,
          "payloadJson": $payloadJson
          ${fetchedAt?.let { """, "fetchedAt": "$it"""" } ?: ""},
          "requestScope": "$requestScope"
          ${bidNtceNo?.let { """, "bidNtceNo": "$it"""" } ?: ""}
          ${bidNtceOrd?.let { """, "bidNtceOrd": "$it"""" } ?: ""}
          ${collectionRunId?.let { """, "collectionRunId": $it""" } ?: ""}
          ${collectionOperation?.let { """, "collectionOperation": "$it"""" } ?: ""}
        }
        """.trimIndent()

    @Suppress("UNCHECKED_CAST")
    private fun anyCommand(): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        any(BidNoticeParticipationRegionSourcePayloadIngestCommand::class.java) ?: commandPlaceholder()

    private fun commandPlaceholder(): BidNoticeParticipationRegionSourcePayloadIngestCommand =
        BidNoticeParticipationRegionSourcePayloadIngestCommand(
            source = "NARA",
            operation = OPERATION,
            requestKey = REQUEST_KEY,
            bidNtceNo = null,
            bidNtceOrd = null,
            requestParams = jsonMapper.readTree("{}"),
            payloadJson = jsonMapper.readTree("{}"),
            fetchedAt = OffsetDateTime.parse("2026-07-10T10:30:00+09:00"),
            requestScope = BidNoticeParticipationRegionRequestScope.WINDOW,
            collectionRunId = 101,
            collectionOperation = NaraCollectionRunOperation.PARTICIPATION_REGION,
        )

    private companion object {
        private const val ENDPOINT = "/internal/v1/nara/bid-notice-participation-regions/source-payloads"
        private const val OPERATION = "getBidPblancListInfoPrtcptPsblRgn"
        private const val REQUEST_KEY = "nara-participation-region:2026-07-10:run=101:page=1"
        private const val BID_NTCE_NO = "R26BK01234567"
        private const val BID_NTCE_ORD = "000"
    }
}
