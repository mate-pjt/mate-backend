package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeAValueState
import kr.co.mate.mate_api.domain.bid.entity.baseamount.BidNoticeBaseAmountCollectionState
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckSchedule
import java.time.OffsetDateTime

/** 기초금액 collection state와 A state의 재확인 lifecycle 전진을 계산하는 application 정책이다. */
object BidNoticeBaseAmountLifecyclePolicy {
    /** 기초금액 공개 상태와 재확인 기준일(마감일, 없으면 개찰일)을 기준으로 저장할 lifecycle과 A 대기 종료 여부를 계산한다. */
    fun advanceCollectionState(
        state: BidNoticeBaseAmountCollectionState,
        checkedAt: OffsetDateTime,
        recheckBaseDate: OffsetDateTime?,
    ): BidNoticeBaseAmountCollectionLifecycleDecision {
        if (state.publicationStatus == BidNoticeBaseAmountPublicationStatus.PUBLISHED) {
            return BidNoticeBaseAmountCollectionLifecycleDecision(
                state =
                    state.copy(
                        lastCheckedAt = laterOf(state.lastCheckedAt, checkedAt),
                        nextCheckAt = null,
                        recheckEndedAt = null,
                        recheckEndReason = null,
                    ),
                exhaustWaitingAValue = false,
            )
        }
        if (
            state.publicationStatus == BidNoticeBaseAmountPublicationStatus.RECHECK_EXHAUSTED ||
            !checkedAt.isStrictlyAfter(state.lastCheckedAt) ||
            recheckBaseDate == null
        ) {
            return BidNoticeBaseAmountCollectionLifecycleDecision(state = null, exhaustWaitingAValue = false)
        }
        return when (val schedule = BidNoticeBaseAmountRecheckPolicy.nextSchedule(checkedAt, recheckBaseDate)) {
            is BidNoticeBaseAmountRecheckSchedule.Next ->
                BidNoticeBaseAmountCollectionLifecycleDecision(
                    state =
                        state.copy(
                            lastCheckedAt = checkedAt,
                            nextCheckAt = schedule.nextCheckAt,
                            recheckEndedAt = null,
                            recheckEndReason = null,
                        ),
                    exhaustWaitingAValue = false,
                )

            BidNoticeBaseAmountRecheckSchedule.Exhausted ->
                BidNoticeBaseAmountCollectionLifecycleDecision(
                    state =
                        state.copy(
                            publicationStatus = BidNoticeBaseAmountPublicationStatus.RECHECK_EXHAUSTED,
                            lastCheckedAt = checkedAt,
                            nextCheckAt = null,
                            recheckEndedAt = checkedAt,
                            recheckEndReason = EXHAUSTED_REASON,
                        ),
                    exhaustWaitingAValue = true,
                )
        }
    }

    /** A 획득 상태와 재확인 기준일(마감일, 없으면 개찰일)을 기준으로 저장할 재확인 lifecycle을 계산한다. */
    fun advanceAValueState(
        state: BidNoticeAValueState,
        checkedAt: OffsetDateTime,
        recheckBaseDate: OffsetDateTime?,
    ): BidNoticeAValueState? {
        if (
            state.acquisitionStatus == BidNoticeAValueAcquisitionStatus.PUBLISHED ||
            state.acquisitionStatus == BidNoticeAValueAcquisitionStatus.NOT_APPLICABLE
        ) {
            return state.copy(
                lastCheckedAt = laterOf(state.lastCheckedAt, checkedAt),
                nextCheckAt = null,
                recheckEndedAt = null,
                recheckEndReason = null,
            )
        }
        if (
            state.acquisitionStatus !in RECHECKABLE_A_STATUSES ||
            !checkedAt.isStrictlyAfter(state.lastCheckedAt) ||
            recheckBaseDate == null
        ) {
            return null
        }
        return when (val schedule = BidNoticeBaseAmountRecheckPolicy.nextSchedule(checkedAt, recheckBaseDate)) {
            is BidNoticeBaseAmountRecheckSchedule.Next ->
                state.copy(
                    lastCheckedAt = checkedAt,
                    nextCheckAt = schedule.nextCheckAt,
                    recheckEndedAt = null,
                    recheckEndReason = null,
                )

            BidNoticeBaseAmountRecheckSchedule.Exhausted ->
                state.copy(
                    acquisitionStatus = BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED,
                    lastCheckedAt = checkedAt,
                    nextCheckAt = null,
                    recheckEndedAt = checkedAt,
                    recheckEndReason = EXHAUSTED_REASON,
                )
        }
    }

    /** 기초금액 재확인이 끝날 때 아직 기초금액을 기다리는 A 상태를 같은 시각으로 종료한다. */
    fun exhaustWaitingAValue(
        state: BidNoticeAValueState,
        checkedAt: OffsetDateTime,
    ): BidNoticeAValueState? =
        if (state.acquisitionStatus == BidNoticeAValueAcquisitionStatus.WAITING_BASE_AMOUNT) {
            state.copy(
                acquisitionStatus = BidNoticeAValueAcquisitionStatus.RECHECK_EXHAUSTED,
                lastCheckedAt = checkedAt,
                nextCheckAt = null,
                recheckEndedAt = checkedAt,
                recheckEndReason = EXHAUSTED_REASON,
            )
        } else {
            null
        }

    /** lifecycle 시각이 역행하지 않도록 기존 값과 후보 중 더 늦은 시각을 반환한다. */
    private fun laterOf(
        current: OffsetDateTime?,
        candidate: OffsetDateTime,
    ): OffsetDateTime = if (candidate.isStrictlyAfter(current)) candidate else requireNotNull(current)

    /** 기존 시각이 없거나 후보가 실제로 더 최신인지 판정한다. */
    private fun OffsetDateTime.isStrictlyAfter(other: OffsetDateTime?): Boolean = other == null || isAfter(other)

    private val RECHECKABLE_A_STATUSES =
        setOf(
            BidNoticeAValueAcquisitionStatus.APPLICABILITY_UNKNOWN,
            BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED,
        )
    private const val EXHAUSTED_REASON = "DEADLINE_GRACE_PERIOD_EXPIRED"
}

/** collection lifecycle 저장 값과 함께 종료 시 A 대기 상태도 소진해야 하는지 전달한다. */
data class BidNoticeBaseAmountCollectionLifecycleDecision(
    val state: BidNoticeBaseAmountCollectionState?,
    val exhaustWaitingAValue: Boolean,
)
