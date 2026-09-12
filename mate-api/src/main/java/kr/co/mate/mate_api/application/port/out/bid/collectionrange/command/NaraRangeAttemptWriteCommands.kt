package kr.co.mate.mate_api.application.port.out.bid.collectionrange.command

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptTargetIdentity
import java.time.Instant
import java.util.UUID

/** 대상 잠금 뒤 확정한 실제 그룹으로 첫 시도를 저장하는 입력이다. */
data class NaraRangeAttemptPrepareSaveCommand(
    val identity: NaraRangeAttemptTargetIdentity,
    val preparedAt: Instant,
)

/** 새로 생성한 strict run과 최초 처리권을 한 번 연결할 저장 입력이다. 시간과 그룹 순서는 잠금 뒤 서버가 결정한다. */
data class NaraRangeAttemptBindSaveCommand(
    val targetId: Long,
    val attemptId: Long,
    val runId: Long,
    val claimKey: UUID,
    val claimedAt: Instant,
    val leaseExpiresAt: Instant,
    val processingDeadlineAt: Instant,
    val resetWatermarks: Map<NaraCollectionCoverageGroup, Long>,
)

/** group/target/attempt 잠금 뒤 확인한 마지막 응답과 다음 갱신을 비교하여 한 번 저장한다. */
data class NaraRangeLeaseRenewSaveCommand(
    val attemptId: Long,
    val claimKey: UUID,
    val generation: Long,
    val expectedSequence: Long,
    val expectedLeaseExpiresAt: Instant,
    val renewalSequence: Long,
    val renewalKey: UUID,
    val renewedAt: Instant,
    val leaseExpiresAt: Instant,
)
