package kr.co.mate.mate_api.application.service.bid.collectionrange

import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeJobWriteLink
import kr.co.mate.mate_api.application.port.out.bid.collectionrange.NaraRangeRunWriteLink
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptBinding
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetState
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeRunWriteMode
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeWriteOwnership
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import org.springframework.transaction.support.TransactionSynchronization

/**
 * 같은 실제 transaction 안에서만 마지막 검산에 쓰는 연결이다. HTTP 응답이나 재사용 가능한 허가 token이 아니다.
 * owner가 null인 정상 legacy도 transaction 수명은 동일하게 제한한다. 생성은 fence service가 소유한다.
 */
class NaraRangeLockedWriteContext internal constructor(
    val ownership: NaraRangeWriteOwnership?,
    internal val run: NaraRangeRunWriteLink?,
    internal val job: NaraRangeJobWriteLink?,
    internal val marker: TransactionSynchronization,
    internal val binding: NaraRangeAttemptBinding?,
    internal val target: NaraRangeAttemptTargetState?,
    internal val operation: NaraCollectionRunOperation = NaraCollectionRunOperation.BID_NOTICE_LIST,
    internal val mode: NaraRangeRunWriteMode = NaraRangeRunWriteMode.SOURCE,
) {
    internal var jobVerified: Boolean = job == null
}
