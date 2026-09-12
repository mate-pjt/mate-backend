package kr.co.mate.mate_api.domain.bid.collectionrange

import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoverageGroup
import kr.co.mate.mate_api.domain.bid.collectioncoverage.NaraCollectionCoveragePlan
import java.time.Instant
import java.util.UUID

/** PREPARED는 실제 시도 identity만 있으며 CLAIMED부터 한 개의 실제 run에 연결된다. */
enum class NaraRangeAttemptStatus { PREPARED, CLAIMED }

/** 저장된 처리권 시각의 현재 유효성이다. 원문 저장 경계의 fence를 대신하지 않는다. */
enum class NaraRangeClaimValidity { NOT_CLAIMED, VALID, LEASE_EXPIRED, PROCESSING_DEADLINE_EXCEEDED }

/** 그룹 잠금 전후에 대조할 서버 소유 불변 대상이다. request 입력에서 범위를 다시 받지 않는다. */
data class NaraRangeAttemptTargetIdentity(
    val requestId: Long,
    val targetId: Long,
    val coveragePlan: NaraCollectionCoveragePlan,
    val queueDeadlineAt: Instant,
    val collectionProfile: NaraRangeCollectionProfile = NaraRangeCollectionProfile.LIST_ONLY,
)

/** 불변 대상과 별개로 잠금 뒤 다시 확인할 현재 예약·연결 상태다. */
data class NaraRangeAttemptTargetState(
    val identity: NaraRangeAttemptTargetIdentity,
    val status: NaraRangeTargetStatus,
    val currentAttemptId: Long?,
    val allGroupsHeld: Boolean,
    val requestActive: Boolean = true,
)

/** 최초 연결 이후 변경하지 않는 run·처리권과 그룹별 정책 순서 기준이다. claimKey는 비밀이 아닌 멱등 identity다. */
data class NaraRangeClaimBinding(
    val claimKey: UUID,
    val generation: Long,
    val runId: Long,
    val claimedAt: Instant,
    val leaseExpiresAt: Instant,
    val processingDeadlineAt: Instant,
    val resetWatermarks: Map<NaraCollectionCoverageGroup, Long>,
)

/** 서버가 준비한 하나의 논리 시도다. 같은 시도를 복원할 때 새 run 또는 새 deadline을 만들지 않는다. */
data class NaraRangeAttemptBinding(
    val attemptId: Long,
    val targetIdentity: NaraRangeAttemptTargetIdentity,
    val attemptNumber: Int,
    val dagRunId: String,
    val collectionRunKey: String,
    val preparedAt: Instant,
    val status: NaraRangeAttemptStatus,
    val claim: NaraRangeClaimBinding?,
    val leaseRenewal: NaraRangeLeaseRenewalState? = claim?.let { NaraRangeLeaseRenewalState(it.leaseExpiresAt, 0, null, null) },
) {
    val targetId: Long get() = targetIdentity.targetId
}

/** 최초 claim의 불변 값과 현재 lease의 시간 유효성을 분리한다. 예약·reset·실제 쓰기 권한은 별도 경계에서 확인한다. */
object NaraRangeAttemptBindingPolicy {
    /**
     * 고정 시각을 바꾸지 않고 현재 처리권의 시간 조건을 계산한다.
     * @param binding 저장된 최초 시도·run 연결이다.
     * @param asOf 잠금 뒤 서버가 읽은 현재 시각이다. 만료 경계 자체부터 무효다.
     * @return 미연결은 NOT_CLAIMED, 전체 마감 초과가 lease 만료보다 우선하며 유효한 시각 범위만 VALID다.
     */
    fun validity(
        binding: NaraRangeAttemptBinding,
        asOf: Instant,
    ): NaraRangeClaimValidity {
        val claim = binding.claim ?: return NaraRangeClaimValidity.NOT_CLAIMED
        val current = binding.leaseRenewal ?: return NaraRangeClaimValidity.NOT_CLAIMED
        return when {
            asOf >= claim.processingDeadlineAt -> NaraRangeClaimValidity.PROCESSING_DEADLINE_EXCEEDED
            asOf >= current.currentLeaseExpiresAt -> NaraRangeClaimValidity.LEASE_EXPIRED
            else -> NaraRangeClaimValidity.VALID
        }
    }
}
