package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunTargetSummary
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.global.config.SecurityConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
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
import java.time.OffsetDateTime

@WebMvcTest(NaraCollectionRunController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraCollectionRunControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var useCase: NaraCollectionRunCreateUseCase

    @MockitoBean
    private lateinit var completeUseCase: NaraCollectionRunOperationCompleteUseCase

    @MockitoBean
    private lateinit var failureUseCase: NaraCollectionRunOperationFailureUseCase

    @MockitoBean
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    @Test
    @DisplayName("정상 요청은 수집 실행 묶음을 생성하고 201을 반환한다")
    fun create_validRequest_returnsCreatedAndMapsCommand() {
        var capturedCommand: NaraCollectionRunCreateCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            result(duplicate = false)
        }.`when`(useCase).create(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.collectionRunId").value(1))
            .andExpect(jsonPath("$.data.collectionRunKey").value(COLLECTION_RUN_KEY))
            .andExpect(jsonPath("$.data.status").value("RUNNING"))
            .andExpect(jsonPath("$.data.operations[0].operation").value("BID_NOTICE_LIST"))
            .andExpect(jsonPath("$.data.operations[0].status").value("PENDING"))
            .andExpect(jsonPath("$.data.operations[1].operation").value("LICENSE_LIMIT"))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)
        assertThat(command.collectionRunKey).isEqualTo(COLLECTION_RUN_KEY)
        assertThat(command.collectionMode).isEqualTo(NaraCollectionMode.INCREMENTAL)
        assertThat(command.windowStart).isEqualTo(OffsetDateTime.parse("2026-07-07T10:00:00+09:00"))
        assertThat(command.windowEnd).isEqualTo(OffsetDateTime.parse("2026-07-07T10:29:59+09:00"))
        assertThat(command.operations).containsExactly(NaraCollectionRunOperation.BID_NOTICE_LIST, NaraCollectionRunOperation.LICENSE_LIMIT)
    }

    @Test
    @DisplayName("중복 요청 결과는 200을 반환한다")
    fun create_duplicateResult_returnsOk() {
        doAnswer { result(duplicate = true) }.`when`(useCase).create(anyCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson()),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.duplicate").value(true))
    }

    @Test
    fun create_optionalCoverageMapsCommandAndReturnsPersistedPlan() {
        var captured: NaraCollectionRunCreateCommand? = null
        val accepted =
            kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlanResult(
                1,
                OffsetDateTime.parse("2026-07-07T01:00:00Z"),
                OffsetDateTime.parse("2026-07-07T01:30:00Z"),
                100,
                listOf(
                    kr.co.mate.mate_api.application.port.input.bid.collectioncoverage.NaraCollectionCoveragePlannedGroupResult(
                        kr.co.mate.mate_api.domain.bid.entity.enums.NaraSourceOperation.GET_BID_PBLANC_LIST_INFO_CNSTWK,
                        kr.co.mate.mate_api.domain.nara.entity.enums.NaraBidNoticeQueryType.REGISTERED_AT,
                    ),
                ),
            )
        doAnswer { invocation ->
            captured = invocation.getArgument(0)
            result(duplicate = false).copy(coveragePlan = accepted)
        }.`when`(useCase).create(anyCommand())
        val request =
            validRequestJson().trim().dropLast(1) +
                """
                ,
                "coverage":{"version":1,"windowStart":"2026-07-07T10:00:00+09:00","windowEndExclusive":"2026-07-07T10:30:00+09:00","pageSize":100,"expectedGroups":[{"sourceOperation":"GET_BID_PBLANC_LIST_INFO_CNSTWK","queryType":"REGISTERED_AT"}]}}
                """.trimIndent()
        mockMvc
            .perform(post("/internal/v1/nara/collection-runs").contentType(MediaType.APPLICATION_JSON).content(request))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.coveragePlan.version").value(1))
            .andExpect(jsonPath("$.data.coveragePlan.windowStart").value("2026-07-07T01:00:00Z"))
            .andExpect(jsonPath("$.data.coveragePlan.expectedGroups[0].queryType").value("REGISTERED_AT"))
        assertThat(captured!!.coverage!!.pageSize).isEqualTo(100)
        assertThat(captured!!.coverage!!.windowEndExclusive.toInstant()).isEqualTo(accepted.windowEndExclusive.toInstant())
    }

    @Test
    @DisplayName("수집 시간 범위가 역전되면 400을 반환하고 use case를 호출하지 않는다")
    fun create_invalidWindow_returnsBadRequest() {
        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        validRequestJson(
                            windowStart = "2026-07-07T10:30:00+09:00",
                            windowEnd = "2026-07-07T10:00:00+09:00",
                        ),
                    ),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(useCase)
    }

    @Test
    @DisplayName("작업 완료 요청은 complete use case를 호출하고 처리 결과를 반환한다")
    fun complete_validRequest_returnsOkAndMapsCommand() {
        var capturedCommand: NaraCollectionRunOperationCompleteCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            completeResult()
        }.`when`(completeUseCase).complete(anyCompleteCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs/1/operations/LICENSE_LIMIT/complete")
                    .contentType(MediaType.APPLICATION_JSON),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.collectionRunId").value(1))
            .andExpect(jsonPath("$.data.runStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.operation").value("LICENSE_LIMIT"))
            .andExpect(jsonPath("$.data.operationStatus").value("COMPLETED"))
            .andExpect(jsonPath("$.data.totalNoticeCount").value(3))
            .andExpect(jsonPath("$.data.hasRowsCount").value(1))
            .andExpect(jsonPath("$.data.noRowsCount").value(2))
            .andExpect(jsonPath("$.data.failedCount").value(0))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        val command = requireNotNull(capturedCommand)
        assertThat(command.collectionRunId).isEqualTo(1)
        assertThat(command.operation).isEqualTo(NaraCollectionRunOperation.LICENSE_LIMIT)
    }

    @Test
    @DisplayName("PURCHASE_ITEM 완료 HTTP는 skipped를 포함한 target 등식을 보존한다")
    fun complete_purchaseItem_returnsCompleteTargetSummary() {
        doAnswer {
            completeResult().copy(
                operation = NaraCollectionRunOperation.PURCHASE_ITEM,
                targetSummary = NaraCollectionRunTargetSummary(7, 2, 1, 3, 1),
            )
        }.`when`(completeUseCase).complete(anyCompleteCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs/1/operations/PURCHASE_ITEM/complete")
                    .contentType(MediaType.APPLICATION_JSON),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.operation").value("PURCHASE_ITEM"))
            .andExpect(jsonPath("$.data.targetSummary.selectedTargetCount").value(7))
            .andExpect(jsonPath("$.data.targetSummary.sourcePayloadReceivedTargetCount").value(2))
            .andExpect(jsonPath("$.data.targetSummary.externalCallFailedTargetCount").value(1))
            .andExpect(jsonPath("$.data.targetSummary.skippedTargetCount").value(3))
            .andExpect(jsonPath("$.data.targetSummary.missingTargetCount").value(1))
    }

    @Test
    @DisplayName("작업 실패 요청은 안전한 오류 정보와 종료된 후속 작업을 반환한다")
    fun fail_validRequest_returnsOkAndMapsCommand() {
        var capturedCommand: NaraCollectionRunOperationFailureCommand? = null
        doAnswer { invocation ->
            capturedCommand = invocation.getArgument(0)
            NaraCollectionRunOperationFailureResult(
                collectionRunId = 1,
                runStatus = NaraCollectionRunStatus.FAILED,
                operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                operationStatus = NaraCollectionRunOperationStatus.FAILED,
                skippedOperations = listOf(NaraCollectionRunOperation.BASE_AMOUNT),
                abortedOperations = listOf(NaraCollectionRunOperation.PARTICIPATION_REGION),
                duplicate = false,
            )
        }.`when`(failureUseCase).fail(anyFailureCommand())

        mockMvc
            .perform(
                post("/internal/v1/nara/collection-runs/1/operations/LICENSE_LIMIT/failure")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"errorCode":"AIRFLOW_TASK_FAILED","errorMessage":"수집 실패"}"""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.runStatus").value("FAILED"))
            .andExpect(jsonPath("$.data.operationStatus").value("FAILED"))
            .andExpect(jsonPath("$.data.skippedOperations[0]").value("BASE_AMOUNT"))
            .andExpect(jsonPath("$.data.abortedOperations[0]").value("PARTICIPATION_REGION"))
            .andExpect(jsonPath("$.data.duplicate").value(false))

        assertThat(capturedCommand)
            .isEqualTo(
                NaraCollectionRunOperationFailureCommand(
                    collectionRunId = 1,
                    operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                    errorCode = "AIRFLOW_TASK_FAILED",
                    errorMessage = "수집 실패",
                ),
            )
    }

    private fun result(duplicate: Boolean): NaraCollectionRunCreateResult =
        NaraCollectionRunCreateResult(
            collectionRunId = 1,
            collectionRunKey = COLLECTION_RUN_KEY,
            status = NaraCollectionRunStatus.RUNNING,
            operations =
                listOf(
                    NaraCollectionRunOperationResult(
                        operation = NaraCollectionRunOperation.BID_NOTICE_LIST,
                        status = NaraCollectionRunOperationStatus.PENDING,
                    ),
                    NaraCollectionRunOperationResult(
                        operation = NaraCollectionRunOperation.LICENSE_LIMIT,
                        status = NaraCollectionRunOperationStatus.PENDING,
                    ),
                ),
            duplicate = duplicate,
        )

    private fun completeResult(): NaraCollectionRunOperationCompleteResult =
        NaraCollectionRunOperationCompleteResult(
            collectionRunId = 1,
            runStatus = NaraCollectionRunStatus.COMPLETED,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            operationStatus = NaraCollectionRunOperationStatus.COMPLETED,
            totalNoticeCount = 3,
            hasRowsCount = 1,
            noRowsCount = 2,
            failedCount = 0,
            targetSummary = null,
            bidResultSummary = null,
            duplicate = false,
        )

    private fun validRequestJson(
        windowStart: String = "2026-07-07T10:00:00+09:00",
        windowEnd: String = "2026-07-07T10:29:59+09:00",
    ): String =
        """
        {
          "collectionRunKey": "$COLLECTION_RUN_KEY",
          "collectionMode": "INCREMENTAL",
          "windowStart": "$windowStart",
          "windowEnd": "$windowEnd",
          "operations": ["BID_NOTICE_LIST", "LICENSE_LIMIT"]
        }
        """.trimIndent()

    @Suppress("UNCHECKED_CAST")
    private fun anyCommand(): NaraCollectionRunCreateCommand = any(NaraCollectionRunCreateCommand::class.java) ?: commandPlaceholder()

    @Suppress("UNCHECKED_CAST")
    private fun anyCompleteCommand(): NaraCollectionRunOperationCompleteCommand =
        any(NaraCollectionRunOperationCompleteCommand::class.java) ?: completeCommandPlaceholder()

    private fun anyFailureCommand(): NaraCollectionRunOperationFailureCommand =
        any(NaraCollectionRunOperationFailureCommand::class.java) ?: failureCommandPlaceholder()

    private fun commandPlaceholder(): NaraCollectionRunCreateCommand =
        NaraCollectionRunCreateCommand(
            collectionRunKey = COLLECTION_RUN_KEY,
            collectionMode = NaraCollectionMode.INCREMENTAL,
            windowStart = OffsetDateTime.parse("2026-07-07T10:00:00+09:00"),
            windowEnd = OffsetDateTime.parse("2026-07-07T10:29:59+09:00"),
            operations = listOf(NaraCollectionRunOperation.BID_NOTICE_LIST),
        )

    private fun completeCommandPlaceholder(): NaraCollectionRunOperationCompleteCommand =
        NaraCollectionRunOperationCompleteCommand(
            collectionRunId = 1,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
        )

    private fun failureCommandPlaceholder(): NaraCollectionRunOperationFailureCommand =
        NaraCollectionRunOperationFailureCommand(
            collectionRunId = 1,
            operation = NaraCollectionRunOperation.LICENSE_LIMIT,
            errorCode = "AIRFLOW_TASK_FAILED",
            errorMessage = "수집 실패",
        )

    private companion object {
        private const val COLLECTION_RUN_KEY = "nara-20260707-1000-1029-incremental"
    }
}
