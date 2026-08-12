package kr.co.mate.mate_api.adapter.input.web.bid

import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunTargetSummary
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.config.SecurityConfig
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(NaraCollectionRunController::class)
@AutoConfigureMockMvc
@Import(SecurityConfig::class)
class NaraCollectionRunReadinessControllerTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var createUseCase: NaraCollectionRunCreateUseCase

    @MockitoBean
    private lateinit var completeUseCase: NaraCollectionRunOperationCompleteUseCase

    @MockitoBean
    private lateinit var failureUseCase: NaraCollectionRunOperationFailureUseCase

    @MockitoBean
    private lateinit var readinessUseCase: NaraCollectionRunOperationReadinessUseCase

    @ParameterizedTest
    @EnumSource(
        value = NaraCollectionRunOperation::class,
        names = ["BID_NOTICE_LIST", "LICENSE_LIMIT", "PARTICIPATION_REGION"],
    )
    @DisplayName("지원하는 작업의 완료 준비 상태를 CommonResponse로 반환한다")
    fun getReadiness_supportedOperation_returnsOkAndMapsQuery(operation: NaraCollectionRunOperation) {
        var capturedQuery: NaraCollectionRunOperationReadinessQuery? = null
        doAnswer { invocation ->
            capturedQuery = invocation.getArgument(0)
            readinessResult(operation)
        }.`when`(readinessUseCase).getReadiness(anyReadinessQuery())

        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/$COLLECTION_RUN_ID/operations/$operation/readiness"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.isSuccess").value(true))
            .andExpect(jsonPath("$.data.collectionRunId").value(COLLECTION_RUN_ID))
            .andExpect(jsonPath("$.data.operation").value(operation.name))
            .andExpect(jsonPath("$.data.sourcePayloadCount").value(4))
            .andExpect(jsonPath("$.data.pendingPayloadCount").value(0))
            .andExpect(jsonPath("$.data.processedPayloadCount").value(2))
            .andExpect(jsonPath("$.data.partiallyProcessedPayloadCount").value(1))
            .andExpect(jsonPath("$.data.failedPayloadCount").value(1))
            .andExpect(jsonPath("$.data.itemCount").value(20))
            .andExpect(jsonPath("$.data.failedItemCount").value(3))
            .andExpect(jsonPath("$.data.readyToComplete").value(true))
            .andExpect(jsonPath("$.data.terminalCount").doesNotExist())

        assertThat(capturedQuery)
            .isEqualTo(NaraCollectionRunOperationReadinessQuery(COLLECTION_RUN_ID, operation))
    }

    @Test
    @DisplayName("PURCHASE_ITEM 완료 준비 HTTP는 skipped를 포함한 target 등식을 보존한다")
    fun getReadiness_purchaseItem_returnsCompleteTargetSummary() {
        doAnswer {
            readinessResult(NaraCollectionRunOperation.PURCHASE_ITEM).copy(
                targetSummary = NaraCollectionRunTargetSummary(7, 2, 1, 3, 1),
                readyToComplete = false,
            )
        }.`when`(readinessUseCase).getReadiness(anyReadinessQuery())

        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/$COLLECTION_RUN_ID/operations/PURCHASE_ITEM/readiness"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.targetSummary.selectedTargetCount").value(7))
            .andExpect(jsonPath("$.data.targetSummary.sourcePayloadReceivedTargetCount").value(2))
            .andExpect(jsonPath("$.data.targetSummary.externalCallFailedTargetCount").value(1))
            .andExpect(jsonPath("$.data.targetSummary.skippedTargetCount").value(3))
            .andExpect(jsonPath("$.data.targetSummary.missingTargetCount").value(1))
            .andExpect(jsonPath("$.data.readyToComplete").value(false))
    }

    @Test
    @DisplayName("enum으로 변환할 수 없는 작업 경로는 C001을 반환하고 use case를 호출하지 않는다")
    fun getReadiness_unknownOperation_returnsInvalidInput() {
        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/$COLLECTION_RUN_ID/operations/UNKNOWN/readiness"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(readinessUseCase)
    }

    @Test
    @DisplayName("숫자로 변환할 수 없는 수집 실행 ID는 C001을 반환하고 use case를 호출하지 않는다")
    fun getReadiness_nonNumericCollectionRunId_returnsInvalidInput() {
        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/not-a-number/operations/BID_NOTICE_LIST/readiness"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))

        verifyNoInteractions(readinessUseCase)
    }

    @Test
    @DisplayName("지원하지 않는 enum 작업을 서비스가 거부하면 C001을 반환한다")
    fun getReadiness_unsupportedEnumOperation_returnsInvalidInput() {
        doAnswer {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "지원하지 않는 작업")
        }.`when`(readinessUseCase).getReadiness(anyReadinessQuery())

        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/$COLLECTION_RUN_ID/operations/BASE_AMOUNT/readiness"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    @Test
    @DisplayName("양수가 아닌 수집 실행 ID를 서비스가 거부하면 C001을 반환한다")
    fun getReadiness_zeroCollectionRunId_returnsInvalidInput() {
        doAnswer {
            throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "collectionRunId는 양수여야 합니다.")
        }.`when`(readinessUseCase).getReadiness(anyReadinessQuery())

        mockMvc
            .perform(get("/internal/v1/nara/collection-runs/0/operations/BID_NOTICE_LIST/readiness"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.isSuccess").value(false))
            .andExpect(jsonPath("$.code").value("C001"))
    }

    private fun readinessResult(operation: NaraCollectionRunOperation) =
        NaraCollectionRunOperationReadinessResult(
            collectionRunId = COLLECTION_RUN_ID,
            operation = operation,
            sourcePayloadCount = 4,
            pendingPayloadCount = 0,
            processedPayloadCount = 2,
            partiallyProcessedPayloadCount = 1,
            failedPayloadCount = 1,
            itemCount = 20,
            failedItemCount = 3,
            targetSummary = null,
            bidResultStage = null,
            readyToComplete = true,
        )

    @Suppress("UNCHECKED_CAST")
    private fun anyReadinessQuery(): NaraCollectionRunOperationReadinessQuery =
        any(NaraCollectionRunOperationReadinessQuery::class.java)
            ?: NaraCollectionRunOperationReadinessQuery(COLLECTION_RUN_ID, NaraCollectionRunOperation.BID_NOTICE_LIST)

    private companion object {
        private const val COLLECTION_RUN_ID = 101L
    }
}
