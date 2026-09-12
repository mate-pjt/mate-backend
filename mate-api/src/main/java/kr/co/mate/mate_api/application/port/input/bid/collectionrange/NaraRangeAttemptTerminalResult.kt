package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTerminal

/** replay는 저장 영수증의 복원이며 현재 실행 권한이나 publication 재실행이 아니다. */
data class NaraRangeAttemptTerminalResult(
    val receipt: NaraRangeAttemptTerminal,
    val replay: Boolean,
)
