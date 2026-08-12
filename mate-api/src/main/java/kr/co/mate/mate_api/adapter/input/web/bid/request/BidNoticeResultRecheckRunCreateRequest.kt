package kr.co.mate.mate_api.adapter.input.web.bid.request

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import kr.co.mate.mate_api.application.port.input.bid.bidresult.BidNoticeResultRecheckRunCreateCommand
import java.time.OffsetDateTime

data class BidNoticeResultRecheckRunCreateRequest(
    @field:NotBlank @field:Size(max = 250) val collectionRunKey: String,
    val windowStart: OffsetDateTime,
    val windowEnd: OffsetDateTime,
    @field:Min(1) @field:Max(100) val limit: Int = 100,
)

fun BidNoticeResultRecheckRunCreateRequest.toCommand() =
    BidNoticeResultRecheckRunCreateCommand(collectionRunKey.trim(), windowStart, windowEnd, limit)
