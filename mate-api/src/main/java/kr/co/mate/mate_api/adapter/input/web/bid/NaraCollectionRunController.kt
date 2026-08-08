package kr.co.mate.mate_api.adapter.input.web.bid

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraCollectionRunCreateRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.NaraCollectionRunOperationFailureRequest
import kr.co.mate.mate_api.adapter.input.web.bid.request.toCommand
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunCreateResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunOperationCompleteResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunOperationFailureResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.NaraCollectionRunOperationReadinessResponse
import kr.co.mate.mate_api.adapter.input.web.bid.response.toResponse
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteCommand
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationCompleteUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureUseCase
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessQuery
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationReadinessUseCase
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Airflow가 나라장터 수집 실행을 생성하고 작업 상태를 확인할 때 사용하는 internal controller다.
 */
@Tag(name = "나라장터 수집 실행 내부 API", description = "Airflow가 호출하는 나라장터 수집 실행 생성·완료·조회 API")
@RestController
@RequestMapping("/internal/v1/nara/collection-runs")
class NaraCollectionRunController(
    private val createUseCase: NaraCollectionRunCreateUseCase,
    private val completeUseCase: NaraCollectionRunOperationCompleteUseCase,
    private val failureUseCase: NaraCollectionRunOperationFailureUseCase,
    private val readinessUseCase: NaraCollectionRunOperationReadinessUseCase,
) {
    /**
     * 수집 시간 범위와 수행할 작업 목록을 받아 수집 실행 묶음을 생성한다.
     */
    @Operation(
        summary = "나라장터 수집 실행 묶음 생성",
        description =
            """
            Airflow가 하나의 시간 범위 수집을 시작할 때 호출한다.
            같은 collectionRunKey가 다시 들어오면 기존 수집 실행 묶음을 반환한다.
            """,
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @Valid @RequestBody request: NaraCollectionRunCreateRequest,
    ): ResponseEntity<CommonResponse<NaraCollectionRunCreateResponse>> {
        val result = createUseCase.create(request.toCommand())
        val status = if (result.duplicate) HttpStatus.OK else HttpStatus.CREATED

        return ResponseEntity
            .status(status)
            .body(CommonResponse.success(result.toResponse()))
    }

    /**
     * Airflow가 특정 수집 작업을 끝까지 조회한 뒤 호출한다.
     */
    @Operation(
        summary = "나라장터 수집 작업 완료",
        description =
            """
            Airflow가 특정 작업을 끝까지 조회했음을 backend에 알린다.
            BID_NOTICE_LIST는 기준 공고 목록을 확정한다.
            LICENSE_LIMIT와 PARTICIPATION_REGION은 공고별 HAS_ROWS/NO_ROWS/FETCH_FAILED 상태를 확정한다.
            PURCHASE_ITEM은 snapshot 전체를 reconcile해 공고별 현재 구매품목 section을 확정한다.
            """,
    )
    @PostMapping(
        "/{collectionRunId}/operations/{operation}/complete",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun complete(
        @PathVariable collectionRunId: Long,
        @PathVariable operation: NaraCollectionRunOperation,
    ): ResponseEntity<CommonResponse<NaraCollectionRunOperationCompleteResponse>> {
        val result =
            completeUseCase.complete(
                NaraCollectionRunOperationCompleteCommand(
                    collectionRunId = collectionRunId,
                    operation = operation,
                ),
            )

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /** Airflow가 작업 실패와 그로 인해 진행할 수 없는 후속 작업 종료를 알린다. */
    @Operation(
        summary = "나라장터 수집 작업 실패",
        description =
            "실패한 작업을 FAILED로 확정하고, 시작하지 않은 후속 작업은 SKIPPED, " +
                "이미 시작된 후속 작업은 ABORTED로 원자적으로 종료한다.",
    )
    @PostMapping(
        "/{collectionRunId}/operations/{operation}/failure",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun fail(
        @PathVariable collectionRunId: Long,
        @PathVariable operation: NaraCollectionRunOperation,
        @Valid @RequestBody request: NaraCollectionRunOperationFailureRequest,
    ): ResponseEntity<CommonResponse<NaraCollectionRunOperationFailureResponse>> {
        val result = failureUseCase.fail(request.toCommand(collectionRunId, operation))

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }

    /** Airflow가 완료 요청 전에 특정 수집 작업의 비동기 처리 상태를 조회한다. */
    @Operation(
        summary = "나라장터 수집 작업 완료 준비 상태 조회",
        description =
            "공통 원문 처리 Job을 집계해 모든 비동기 처리가 끝났는지 반환한다. " +
                "이 결과는 조회 시점의 snapshot이며 실제 완료 요청에서 조건을 다시 검증한다.",
    )
    @GetMapping(
        "/{collectionRunId}/operations/{operation}/readiness",
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun getReadiness(
        @PathVariable collectionRunId: Long,
        @PathVariable operation: NaraCollectionRunOperation,
    ): ResponseEntity<CommonResponse<NaraCollectionRunOperationReadinessResponse>> {
        val result =
            readinessUseCase.getReadiness(
                NaraCollectionRunOperationReadinessQuery(
                    collectionRunId = collectionRunId,
                    operation = operation,
                ),
            )

        return ResponseEntity.ok(CommonResponse.success(result.toResponse()))
    }
}
