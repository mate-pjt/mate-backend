package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import kr.co.mate.mate_api.application.port.input.bid.collectionrun.NaraCollectionRunCreateCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionMode
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/**
 * Airflow가 나라장터 수집 실행 묶음을 생성할 때 보내는 request DTO다.
 */
@Schema(description = "나라장터 수집 실행 묶음 생성 요청")
data class NaraCollectionRunCreateRequest(
    @field:NotBlank
    @field:Schema(description = "Airflow가 만든 수집 실행 멱등 키", example = "nara-20260707-1000-1029-incremental")
    val collectionRunKey: String,
    @field:Schema(description = "수집 모드", example = "INCREMENTAL")
    val collectionMode: NaraCollectionMode,
    @field:Schema(description = "수집 시간 범위 시작 시각", example = "2026-07-07T10:00:00+09:00", type = "string", format = "date-time")
    val windowStart: OffsetDateTime,
    @field:Schema(description = "수집 시간 범위 종료 시각", example = "2026-07-07T10:29:59+09:00", type = "string", format = "date-time")
    val windowEnd: OffsetDateTime,
    @field:NotEmpty
    @field:Schema(description = "이번 수집 실행에서 수행할 작업 목록", example = "[\"BID_NOTICE_LIST\", \"LICENSE_LIMIT\"]")
    val operations: List<NaraCollectionRunOperation>,
    @field:Valid
    val coverage: NaraCollectionCoveragePlanRequest? = null,
)

/**
 * Web request DTO를 수집 실행 생성 command로 바꾼다.
 * @receiver Airflow가 보낸 실행 범위와 optional 증거 계획이다.
 * @return HTTP 표현과 분리된 application command다.
 * @throws MateException run 범위 역전 또는 중복 작업 입력이면 400이다.
 */
fun NaraCollectionRunCreateRequest.toCommand(): NaraCollectionRunCreateCommand {
    validate()

    return NaraCollectionRunCreateCommand(
        collectionRunKey = collectionRunKey.trim(),
        collectionMode = collectionMode,
        windowStart = windowStart,
        windowEnd = windowEnd,
        operations = operations,
        coverage = coverage?.toCommand(),
    )
}

private fun NaraCollectionRunCreateRequest.validate() {
    if (windowStart.isAfter(windowEnd)) {
        invalidInput("windowStart는 windowEnd보다 늦을 수 없습니다.")
    }
    if (operations.distinct().size != operations.size) {
        invalidInput("operations에는 같은 작업을 중복해서 넣을 수 없습니다.")
    }
}

private fun invalidInput(message: String): Nothing =
    throw MateException(
        GlobalErrorCode.INVALID_INPUT_VALUE,
        message,
    )
