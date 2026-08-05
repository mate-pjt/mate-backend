package kr.co.mate.mate_api.adapter.input.web.bid.request

import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeBaseAmountRecheckRunCreateCommand
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import java.time.OffsetDateTime

/** 자동 재확인 대상 선택과 Run 생성을 요청하는 HTTP 입력이다. */
@Schema(description = "기초금액 자동 재확인 Run 생성 요청")
data class BidNoticeBaseAmountRecheckRunCreateRequest(
    @field:NotBlank
    @field:Size(max = 250)
    val collectionRunKey: String,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    @field:Min(1)
    @field:Max(100)
    val limit: Int = 100,
)

/** HTTP 요청을 정규화된 application command로 변환한다. */
fun BidNoticeBaseAmountRecheckRunCreateRequest.toCommand(): BidNoticeBaseAmountRecheckRunCreateCommand {
    if (windowStart.isAfter(windowEnd)) {
        throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "windowStart는 windowEnd보다 늦을 수 없습니다.")
    }
    return BidNoticeBaseAmountRecheckRunCreateCommand(
        collectionRunKey = collectionRunKey.trim(),
        windowStart = windowStart,
        windowEnd = windowEnd,
        limit = limit,
    )
}
