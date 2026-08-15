package kr.co.mate.mate_api.application.port.input.bid.constructioncapability

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import java.math.BigDecimal

/** 공개 공고 상세에서 현재 시공능력평가금액 제한 section을 조회한다. */
fun interface BidNoticeConstructionCapabilityLimitQueryUseCase {
    /** 활성 공고가 소유한 bounded current 제한 목록을 반환한다. */
    fun get(query: BidNoticeConstructionCapabilityLimitQuery): BidNoticeConstructionCapabilityLimitResult
}

/** 시공능력 제한을 조회할 backend 공고 식별자다. */
data class BidNoticeConstructionCapabilityLimitQuery(
    val bidNoticeId: Long,
)

/** 내부 provenance를 제외하고 공개할 시공능력 제한 section이다. */
data class BidNoticeConstructionCapabilityLimitResult(
    val bidNoticeId: Long,
    val limits: List<Item>,
) {
    /** 공고 원문 순서와 현재 업종 해석만 포함한 공개 항목이다. */
    data class Item(
        val groupNo: Int,
        val sequenceNo: Int,
        val rawIndustryName: String,
        val rawIndustryCode: String,
        val requiredAmountKrw: BigDecimal,
        val mappingStatus: BidNoticeConstructionCapabilityLimitMappingStatus,
        val matchedIndustry: MatchedIndustry?,
        val displaySubcategoryName: String?,
    ) {
        override fun toString(): String =
            "Item(groupNo=$groupNo, sequenceNo=$sequenceNo, mappingStatus=$mappingStatus, matched=${matchedIndustry != null})"
    }

    /** 현재 업종 master와 연결된 경우에만 공개하는 식별·표시 정보다. */
    data class MatchedIndustry(
        val id: Long,
        val code: String,
        val name: String,
    )

    override fun toString(): String = "BidNoticeConstructionCapabilityLimitResult(bidNoticeId=$bidNoticeId, limitCount=${limits.size})"
}
