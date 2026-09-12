package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateResult
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationResult
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus

/**
 * 나라장터 수집 실행 묶음 생성 결과를 Airflow에 돌려주는 response DTO다.
 */
@Schema(description = "나라장터 수집 실행 묶음 생성 결과")
data class NaraCollectionRunCreateResponse(
    @field:Schema(description = "backend 수집 실행 묶음 ID", example = "1")
    val collectionRunId: Long,
    @field:Schema(description = "Airflow가 전달한 수집 실행 멱등 키", example = "nara-20260707-1000-1029-incremental")
    val collectionRunKey: String,
    @field:Schema(description = "수집 실행 묶음 전체 상태", example = "RUNNING")
    val status: NaraCollectionRunStatus,
    @field:Schema(description = "수집 실행 안에 등록된 작업 상태 목록")
    val operations: List<NaraCollectionRunOperationResponse>,
    @field:Schema(description = "같은 collectionRunKey가 이미 저장되어 있었는지 여부", example = "false")
    val duplicate: Boolean,
    val coveragePlan: NaraCollectionCoveragePlanResponse? = null,
)

/**
 * 수집 실행 안의 개별 작업 상태 response DTO다.
 */
@Schema(description = "나라장터 수집 실행 작업 상태")
data class NaraCollectionRunOperationResponse(
    @field:Schema(description = "수집 작업 이름", example = "BID_NOTICE_LIST")
    val operation: NaraCollectionRunOperation,
    @field:Schema(description = "수집 작업 상태", example = "PENDING")
    val status: NaraCollectionRunOperationStatus,
)

/**
 * 수락한 실행 결과와 실제 저장 계획을 HTTP 응답으로 옮긴다.
 * @receiver application이 만든 신규 또는 재전송 결과다.
 * @return legacy의 coveragePlan은 null인 생성 응답이다.
 */
fun NaraCollectionRunCreateResult.toResponse(): NaraCollectionRunCreateResponse =
    NaraCollectionRunCreateResponse(
        collectionRunId = collectionRunId,
        collectionRunKey = collectionRunKey,
        status = status,
        operations = operations.map { it.toResponse() },
        duplicate = duplicate,
        coveragePlan = coveragePlan?.toResponse(),
    )

private fun NaraCollectionRunOperationResult.toResponse(): NaraCollectionRunOperationResponse =
    NaraCollectionRunOperationResponse(
        operation = operation,
        status = status,
    )
