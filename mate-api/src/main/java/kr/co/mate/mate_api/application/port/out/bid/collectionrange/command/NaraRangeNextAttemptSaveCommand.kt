package kr.co.mate.mate_api.application.port.out.bid.collectionrange.command

import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import java.time.Instant

/** RETRY_WAIT와 실제 영수증을 잠금 아래 대조한 다음 시도 입력이다. 이전 전체 계획·queue 마감을 그대로 보존한다. */
data class NaraRangeNextAttemptSaveCommand(
    val previous: NaraRangeAttemptBinding,
    val preparedAt: Instant,
)
