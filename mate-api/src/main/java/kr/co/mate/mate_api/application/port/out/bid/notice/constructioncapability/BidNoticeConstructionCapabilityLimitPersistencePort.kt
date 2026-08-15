package kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability

import kr.co.mate.mate_api.application.port.out.bid.notice.model.BidNoticeSourceKey
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimit
import java.time.OffsetDateTime

/** 실제 반영된 공고 버전의 시공능력 제한 current 목록을 원자적으로 교체한다. */
fun interface BidNoticeConstructionCapabilityLimitPersistencePort {
    /** 공고별 기존 active 목록을 닫고, 같은 source payload에서 준비한 전체 목록으로 교체한다. */
    fun replaceAll(
        sourcePayloadId: Long,
        processedAt: OffsetDateTime,
        replacements: List<BidNoticeConstructionCapabilityLimitReplacement>,
    )
}

/** 한 공고 버전에서 원자적으로 검증된 시공능력 제한 전체를 묶는다. */
data class BidNoticeConstructionCapabilityLimitReplacement(
    val noticeKey: BidNoticeSourceKey,
    val sourceNoticeItemIndex: Int,
    val limits: List<BidNoticeConstructionCapabilityLimit>,
) {
    init {
        require(sourceNoticeItemIndex >= 0) { "Construction capability source item index must not be negative" }
        require(limits.size <= MAX_LIMIT_COUNT) { "Construction capability replacement is too large" }
    }

    override fun toString(): String =
        "BidNoticeConstructionCapabilityLimitReplacement(noticeKey=$noticeKey, " +
            "sourceNoticeItemIndex=$sourceNoticeItemIndex, limitCount=${limits.size})"

    private companion object {
        const val MAX_LIMIT_COUNT = 100
    }
}
