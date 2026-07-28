package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunOperationFailureCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation

/** Airflow가 외부 비밀값이나 원문 JSON 없이 수집 작업의 최종 실패를 전달하는 요청이다. */
@Schema(description = "나라장터 수집 작업 최종 실패 요청")
data class NaraCollectionRunOperationFailureRequest(
    @field:NotBlank
    @field:Size(max = 100)
    @field:Pattern(regexp = "[A-Z][A-Z0-9_.-]{0,99}")
    val errorCode: String,
    @field:NotBlank
    @field:Size(max = 1000)
    val errorMessage: String,
)

fun NaraCollectionRunOperationFailureRequest.toCommand(
    collectionRunId: Long,
    operation: NaraCollectionRunOperation,
): NaraCollectionRunOperationFailureCommand =
    NaraCollectionRunOperationFailureCommand(
        collectionRunId = collectionRunId,
        operation = operation,
        errorCode = errorCode.trim(),
        errorMessage = errorMessage.trim(),
    )
