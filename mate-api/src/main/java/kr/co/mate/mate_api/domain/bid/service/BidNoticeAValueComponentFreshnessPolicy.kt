package kr.co.mate.mate_api.domain.bid.service

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import java.time.OffsetDateTime

/** 정상 수집과 정의 재처리가 동일하게 사용하는 A 구성항목 최신성 규칙이다. */
object BidNoticeAValueComponentFreshnessPolicy {
    fun decide(
        existing: BidNoticeAValueComponentVersion?,
        incoming: BidNoticeAValueComponentVersion,
    ): BidNoticeAValueComponentFreshnessDecision {
        existing ?: return BidNoticeAValueComponentFreshnessDecision.APPLY
        if (
            existing.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT &&
            incoming.sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE
        ) {
            return BidNoticeAValueComponentFreshnessDecision.APPLY
        }
        if (
            existing.sourceOperation == BidNoticeBaseAmountSourceOperation.A_VALUE &&
            incoming.sourceOperation == BidNoticeBaseAmountSourceOperation.BASE_AMOUNT
        ) {
            return BidNoticeAValueComponentFreshnessDecision.KEEP
        }
        if (incoming.sourceAt.isAfter(existing.sourceAt)) return BidNoticeAValueComponentFreshnessDecision.APPLY
        if (incoming.sourceAt.isBefore(existing.sourceAt)) return BidNoticeAValueComponentFreshnessDecision.KEEP
        return if (existing.sameValue(incoming)) {
            BidNoticeAValueComponentFreshnessDecision.KEEP
        } else {
            BidNoticeAValueComponentFreshnessDecision.CONFLICT
        }
    }
}

data class BidNoticeAValueComponentVersion(
    val sourceOperation: BidNoticeBaseAmountSourceOperation,
    val sourceAt: OffsetDateTime,
    val amount: Long?,
    val included: Boolean,
    val sourceFlagValue: String?,
) {
    private fun normalizedFlag(): String? = sourceFlagValue?.trim()?.uppercase()?.ifBlank { null }

    fun sameValue(other: BidNoticeAValueComponentVersion): Boolean =
        amount == other.amount &&
            included == other.included &&
            normalizedFlag() == other.normalizedFlag()
}

enum class BidNoticeAValueComponentFreshnessDecision {
    APPLY,
    KEEP,
    CONFLICT,
}
