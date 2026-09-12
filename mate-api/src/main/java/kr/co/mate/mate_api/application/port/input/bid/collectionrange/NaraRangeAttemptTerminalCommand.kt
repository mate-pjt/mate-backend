package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeFinalGroupFailure
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeTerminalOutcome
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership

/** 실제 시도의 최종 보고다. 범위·인증·실패 시각은 caller에게서 받지 않고 서버가 결정한다. */
data class NaraRangeAttemptTerminalCommand(
    val requestId: Long,
    val targetId: Long,
    val ownership: NaraRangeWriteOwnership,
    val outcome: NaraRangeTerminalOutcome,
    val failedGroups: List<NaraRangeFinalGroupFailure>,
)
