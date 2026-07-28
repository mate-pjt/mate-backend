package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/** 실패한 작업과 함께 종료된 후속 작업을 Airflow에 반환한다. */
@Schema(description = "나라장터 수집 작업 최종 실패 결과")
data class NaraCollectionRunOperationFailureResponse(
    val collectionRunId: Long,
    val runStatus: NaraCollectionRunStatus,
    val operation: NaraCollectionRunOperation,
    val operationStatus: NaraCollectionRunOperationStatus,
    val skippedOperations: List<NaraCollectionRunOperation>,
    val abortedOperations: List<NaraCollectionRunOperation>,
    val duplicate: Boolean,
)

fun NaraCollectionRunOperationFailureResult.toResponse(): NaraCollectionRunOperationFailureResponse =
    NaraCollectionRunOperationFailureResponse(
        collectionRunId = collectionRunId,
        runStatus = runStatus,
        operation = operation,
        operationStatus = operationStatus,
        skippedOperations = skippedOperations,
        abortedOperations = abortedOperations,
        duplicate = duplicate,
    )
