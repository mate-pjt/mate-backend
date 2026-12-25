package kr.co.mate.mate_api.application.port.out.bid.analysis.command

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidAmountOutcomeResult
import java.time.OffsetDateTime

/** 끝난 개찰 하나에 AI 투찰가를 넣어 본 결과를 저장하라는 요청이다. */
data class BidForecastOutcomeSaveCommand(
    val bidResultId: Long,
    val outcome: BidAmountOutcomeResult,
    /** 이 뒤에 개찰을 다시 계산하면 다시 넣어 본다. */
    val evaluatedAt: OffsetDateTime,
)
