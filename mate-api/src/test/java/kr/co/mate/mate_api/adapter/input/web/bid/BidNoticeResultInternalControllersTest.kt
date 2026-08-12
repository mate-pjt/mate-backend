package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultDetailTargetSnapshotUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultSourcePayloadIngestionUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportCommand
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportResult
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultTargetFailureReportUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultUnresolvedTargetsResult
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultExternalFailureType
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultRequestScope
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime

@WebMvcTest(
    controllers = [
        BidNoticeResultRecheckRunController::class,
        BidNoticeResultTargetFailureController::class,
        BidNoticeResultDetailTargetController::class,
        BidNoticeResultSourcePayloadController::class,
    ],
)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class BidNoticeResultInternalControllersTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var recheckUseCase: BidNoticeResultRecheckRunCreateUseCase

    @MockitoBean
    private lateinit var failureUseCase: BidNoticeResultTargetFailureReportUseCase

    @MockitoBean
    private lateinit var snapshotUseCase: BidNoticeResultDetailTargetSnapshotUseCase

    @MockitoBean
    private lateinit var unresolvedUseCase: BidNoticeResultUnresolvedTargetQueryUseCase

    @MockitoBean
    private lateinit var ingestionUseCase: BidNoticeResultSourcePayloadIngestionUseCase

    @Test
    fun `재점검 Run 생성 HTTP 경계는 요청을 바인딩하고 201을 반환한다`() {
        `when`(recheckUseCase.create(anyRecheckCommand())).thenReturn(
            BidNoticeResultRecheckRunCreateResult(
                11,
                "MAT67-RUN",
                NaraCollectionRunOperation.BID_RESULT,
                NaraCollectionRunStatus.RUNNING,
                NaraCollectionRunOperationStatus.PENDING,
                0,
                0,
                emptyList(),
                false,
            ),
        )

        mockMvc
            .perform(
                post("/internal/v1/nara/bid-result-recheck-runs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"collectionRunKey":"MAT67-RUN","windowStart":"2026-08-12T00:00:00Z","windowEnd":"2026-08-13T00:00:00Z","limit":10}""",
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.collectionRunId").value(11))
            .andExpect(jsonPath("$.data.duplicate").value(false))
    }

    @Test
    fun `외부 실패 HTTP 경계는 path target과 body를 바인딩하고 결과를 반환한다`() {
        `when`(failureUseCase.report(anyFailureCommand())).thenReturn(
            BidNoticeResultTargetFailureReportResult(11, NaraCollectionRunOperation.BID_RESULT, 22, "EXTERNAL_FAILED", 33, false),
        )

        mockMvc
            .perform(
                post("/internal/v1/nara/bid-result-targets/22/failures")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"collectionRunId":11,"sourceOperation":"GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT","businessType":"CONSTRUCTION","directRequestKey":"direct-22","failedPageNo":1,"errorType":"TIMEOUT","errorCode":"HTTP_504","retryable":true,"failedAt":"2026-08-12T00:00:00Z"}""",
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.targetId").value(22))
            .andExpect(jsonPath("$.data.outcome").value("EXTERNAL_FAILED"))
    }

    @Test
    fun `detail snapshot과 unresolved 조회 HTTP 경계는 생성 상태와 기본 limit을 보존한다`() {
        `when`(snapshotUseCase.create(11)).thenReturn(
            BidNoticeResultDetailTargetSnapshotResult(11, NaraCollectionRunOperation.BID_RESULT, 0, false),
        )
        `when`(unresolvedUseCase.find(11, null, 1000)).thenReturn(
            BidNoticeResultUnresolvedTargetsResult(11, NaraCollectionRunOperation.BID_RESULT, emptyList(), null, false),
        )

        mockMvc
            .perform(post("/internal/v1/nara/collection-runs/11/operations/BID_RESULT/detail-targets"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.selectedTargetCount").value(0))
        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/11/operations/BID_RESULT/unresolved-targets"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.targets").isEmpty)
            .andExpect(jsonPath("$.data.hasNext").value(false))
    }

    @Test
    fun `결과 원문 HTTP 경계는 JSON 객체와 식별자를 바인딩하고 201을 반환한다`() {
        `when`(ingestionUseCase.ingest(anyIngestCommand())).thenReturn(
            BidNoticeResultSourcePayloadIngestResult(
                44,
                55,
                "MAT67-PAYLOAD",
                NaraSourcePayloadJobStatus.RECEIVED,
                0,
                0,
                0,
                0,
                false,
            ),
        )

        mockMvc
            .perform(
                post("/internal/v1/nara/bid-result-source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """{"source":"NARA","sourceOperation":"GET_OPENG_RESULT_LIST_INFO_CNSTWK","requestScope":"WINDOW","businessType":"CONSTRUCTION","requestKey":"MAT67-PAYLOAD","requestParams":{},"payloadJson":{},"fetchedAt":"2026-08-12T00:00:00Z","collectionRunId":11,"collectionOperation":"BID_RESULT","pageNo":1}""",
                    ),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.sourcePayloadId").value(44))
            .andExpect(jsonPath("$.data.processingJobId").value(55))
    }

    private fun anyRecheckCommand(): BidNoticeResultRecheckRunCreateCommand =
        any(BidNoticeResultRecheckRunCreateCommand::class.java)
            ?: BidNoticeResultRecheckRunCreateCommand("placeholder", NOW, NOW.plusDays(1), 1)

    private fun anyFailureCommand(): BidNoticeResultTargetFailureReportCommand =
        any(BidNoticeResultTargetFailureReportCommand::class.java)
            ?: BidNoticeResultTargetFailureReportCommand(
                1,
                1,
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_OPENG_COMPT,
                BidType.CONSTRUCTION,
                "placeholder",
                1,
                BidNoticeResultExternalFailureType.TIMEOUT,
                "TIMEOUT",
                true,
                NOW,
            )

    private fun anyIngestCommand(): BidNoticeResultSourcePayloadIngestCommand =
        any(BidNoticeResultSourcePayloadIngestCommand::class.java)
            ?: BidNoticeResultSourcePayloadIngestCommand(
                "NARA",
                BidNoticeResultSourceOperation.GET_OPENG_RESULT_LIST_INFO_CNSTWK,
                BidNoticeResultRequestScope.WINDOW,
                BidType.CONSTRUCTION,
                "placeholder",
                JSON_MAPPER.readTree("{}"),
                JSON_MAPPER.readTree("{}"),
                NOW,
                1,
                NaraCollectionRunOperation.BID_RESULT,
                1,
                null,
                null,
            )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-12T00:00:00Z")
        val JSON_MAPPER = JsonMapper.builder().build()
    }
}
