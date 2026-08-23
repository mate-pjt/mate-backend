package kr.co.mate.mate_api.application.service.bid.restriction

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import org.springframework.stereotype.Component

/**
 * 한 번의 공식 보강 수집에서 확인된 공고와 실패 근거를 공고별 제한 상태 전이로 나눈다.
 *
 * 정상 행이 확인된 공고를 실패 근거보다 우선하고, 실패한 공고는 마지막으로 게시된 성공 결과를 보존한다.
 * DB 조회와 현재 게시 집합 저장은 이 정책 밖의 persistence 경계가 담당한다.
 */
@Component
class BidNoticeRestrictionTransitionPolicy {
    /** 수집 근거를 서로 겹치지 않는 HAS_ROWS, NO_ROWS, FETCH_FAILED, UNKNOWN 결정으로 변환한다. */
    fun decide(evidence: BidNoticeRestrictionCompletionEvidence): List<BidNoticeRestrictionTransition> {
        evidence.validate()

        val failedNoticeIds =
            (
                evidence.identifiedFailureNoticeIds +
                    if (evidence.hasUnidentifiedFailure) evidence.runNoticeIds else emptySet()
            ) - evidence.confirmedHasRowsNoticeIds
        val noRowsNoticeIds =
            evidence.runNoticeIds -
                evidence.confirmedHasRowsNoticeIds -
                failedNoticeIds -
                evidence.unknownNoticeIds

        return evidence.runNoticeIds
            .sorted()
            .map { bidNoticeId ->
                when (bidNoticeId) {
                    in evidence.confirmedHasRowsNoticeIds ->
                        BidNoticeRestrictionTransition.publish(
                            bidNoticeId = bidNoticeId,
                            outcome = BidNoticeEnrichmentStatus.HAS_ROWS,
                        )
                    in failedNoticeIds ->
                        BidNoticeRestrictionTransition.preserve(
                            bidNoticeId = bidNoticeId,
                            attemptStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                            previous = evidence.publishedStates[bidNoticeId],
                        )
                    in evidence.unknownNoticeIds ->
                        BidNoticeRestrictionTransition.preserve(
                            bidNoticeId = bidNoticeId,
                            attemptStatus = BidNoticeEnrichmentStatus.UNKNOWN,
                            previous = evidence.publishedStates[bidNoticeId],
                        )
                    in noRowsNoticeIds ->
                        BidNoticeRestrictionTransition.publish(
                            bidNoticeId = bidNoticeId,
                            outcome = BidNoticeEnrichmentStatus.NO_ROWS,
                        )
                    else -> error("수집 공고의 제한 상태를 결정하지 못했습니다. bidNoticeId=$bidNoticeId")
                }
            }
    }

    /** persistence가 전달한 공고 집합과 근거 집합이 같은 수집 범위에 속하는지 확인한다. */
    private fun BidNoticeRestrictionCompletionEvidence.validate() {
        require(runNoticeIds.all { it > 0 }) { "수집 공고 ID는 양수여야 합니다." }
        require(confirmedHasRowsNoticeIds.all { it in runNoticeIds }) {
            "정상 행이 확인된 공고는 수집 공고에 포함되어야 합니다."
        }
        require(identifiedFailureNoticeIds.all { it in runNoticeIds }) {
            "식별된 실패 공고는 수집 공고에 포함되어야 합니다."
        }
        require(unknownNoticeIds.all { it in runNoticeIds }) {
            "판단 불가 공고는 수집 공고에 포함되어야 합니다."
        }
        require(confirmedHasRowsNoticeIds.intersect(unknownNoticeIds).isEmpty()) {
            "정상 행과 판단 불가 근거는 같은 공고에 동시에 속할 수 없습니다."
        }
        require(identifiedFailureNoticeIds.intersect(unknownNoticeIds).isEmpty()) {
            "식별된 실패와 판단 불가 근거는 같은 공고에 동시에 속할 수 없습니다."
        }
        require(publishedStates.keys.all { it in runNoticeIds }) {
            "마지막 성공 상태는 수집 공고에 포함된 공고만 전달할 수 있습니다."
        }
    }
}

/** 제한 상태를 확정할 한 수집 작업의 공고와 정상·실패 근거다. */
data class BidNoticeRestrictionCompletionEvidence(
    val runNoticeIds: Set<Long>,
    val confirmedHasRowsNoticeIds: Set<Long>,
    val identifiedFailureNoticeIds: Set<Long>,
    val hasUnidentifiedFailure: Boolean,
    val unknownNoticeIds: Set<Long> = emptySet(),
    val publishedStates: Map<Long, BidNoticeRestrictionPublishedState> = emptyMap(),
)

/** 실패할 때 유지해야 하는 마지막 공식 성공 상태와 확정 boolean이다. */
data class BidNoticeRestrictionPublishedState(
    val outcome: BidNoticeEnrichmentStatus,
    val isRestricted: Boolean,
) {
    init {
        require(outcome == BidNoticeEnrichmentStatus.HAS_ROWS || outcome == BidNoticeEnrichmentStatus.NO_ROWS) {
            "마지막 공식 상태는 HAS_ROWS 또는 NO_ROWS여야 합니다."
        }
        require(isRestricted == (outcome == BidNoticeEnrichmentStatus.HAS_ROWS)) {
            "마지막 공식 상태와 제한 boolean이 일치해야 합니다."
        }
    }
}

/** 공고 하나의 이번 수집 상태와 현재 게시 결과 처리 방식이다. */
data class BidNoticeRestrictionTransition(
    val bidNoticeId: Long,
    val currentAttemptStatus: BidNoticeEnrichmentStatus,
    val publication: BidNoticeRestrictionPublication,
) {
    companion object {
        /** 정상 결과는 현재 게시 집합을 교체하고 outcome에 맞는 boolean을 확정한다. */
        fun publish(
            bidNoticeId: Long,
            outcome: BidNoticeEnrichmentStatus,
        ): BidNoticeRestrictionTransition {
            require(outcome == BidNoticeEnrichmentStatus.HAS_ROWS || outcome == BidNoticeEnrichmentStatus.NO_ROWS) {
                "성공 게시 outcome은 HAS_ROWS 또는 NO_ROWS여야 합니다."
            }
            return BidNoticeRestrictionTransition(
                bidNoticeId = bidNoticeId,
                currentAttemptStatus = outcome,
                publication =
                    BidNoticeRestrictionPublication.Publish(
                        outcome = outcome,
                    ),
            )
        }

        /** 실패나 미확정 시도는 현재 게시 집합을 바꾸지 않고 마지막 성공 결과를 유지한다. */
        fun preserve(
            bidNoticeId: Long,
            attemptStatus: BidNoticeEnrichmentStatus,
            previous: BidNoticeRestrictionPublishedState?,
        ): BidNoticeRestrictionTransition {
            require(
                attemptStatus == BidNoticeEnrichmentStatus.FETCH_FAILED ||
                    attemptStatus == BidNoticeEnrichmentStatus.UNKNOWN,
            ) { "보존 시도 상태는 FETCH_FAILED 또는 UNKNOWN이어야 합니다." }
            return BidNoticeRestrictionTransition(
                bidNoticeId = bidNoticeId,
                currentAttemptStatus = attemptStatus,
                publication =
                    BidNoticeRestrictionPublication.Preserve(
                        publishedState = previous,
                    ),
            )
        }
    }
}

/** 정상 완료 때 현재 게시 집합을 교체할지, 실패 때문에 그대로 유지할지 나타낸다. */
sealed interface BidNoticeRestrictionPublication {
    val isRestricted: Boolean

    /** 정상 완료 결과로 현재 게시 집합과 boolean을 교체한다. */
    data class Publish(
        val outcome: BidNoticeEnrichmentStatus,
    ) : BidNoticeRestrictionPublication {
        override val isRestricted: Boolean = outcome == BidNoticeEnrichmentStatus.HAS_ROWS

        init {
            require(outcome == BidNoticeEnrichmentStatus.HAS_ROWS || outcome == BidNoticeEnrichmentStatus.NO_ROWS) {
                "게시 outcome은 HAS_ROWS 또는 NO_ROWS여야 합니다."
            }
        }
    }

    /** 실패한 시도에서 마지막 정상 게시 상태를 그대로 두며, 성공 이력이 없으면 false placeholder를 유지한다. */
    data class Preserve(
        val publishedState: BidNoticeRestrictionPublishedState?,
    ) : BidNoticeRestrictionPublication {
        override val isRestricted: Boolean = publishedState?.isRestricted ?: false
    }
}
