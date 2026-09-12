package kr.co.mate.mate_api.application.port.input.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeAttemptStatus
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeClaimValidity
import kr.co.mate.mate_api.domain.bid.collectionrange.NaraRangeCollectionProfile
import java.time.Instant
import java.util.UUID

/** 시도 준비·최초 claim의 영속 결과다. 실행 상태·현재 시각 유효성은 고정 binding과 별개로 읽는다. */
data class NaraRangeAttemptResult(
    val requestId: Long,
    val targetId: Long,
    val attemptId: Long,
    val attemptNumber: Int,
    val dagRunId: String,
    val coveragePlan: NaraCollectionCoveragePlan,
    val attemptStatus: NaraRangeAttemptStatus,
    val runId: Long?,
    val preparedAt: Instant,
    val queueDeadlineAt: Instant,
    val claim: NaraRangeClaimBindingResult?,
    val claimValidity: NaraRangeClaimValidity,
    val asOf: Instant,
    /** 최초 claim.leaseExpiresAt와 별개인 현재 lease다. PREPARED는 null이다. */
    val currentLeaseExpiresAt: Instant? = null,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
)

/** 최초 claim 시각과 마감이다. 같은 key 응답이나 설정 변경으로 재계산하지 않는다. */
data class NaraRangeClaimBindingResult(
    val claimKey: UUID,
    val generation: Long,
    val claimedAt: Instant,
    val leaseExpiresAt: Instant,
    val processingDeadlineAt: Instant,
)
