package kr.co.mate.mate_api.application.port.out.bid.notice.constructioncapability

import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import java.math.BigDecimal

/** 활성 공고와 current 시공능력 제한을 내부 provenance 없이 bounded 조회한다. */
fun interface BidNoticeConstructionCapabilityLimitQueryPort {
    /** 공고가 없으면 null, 공고는 있으나 제한이 없으면 빈 목록을 반환한다. */
    fun findByBidNoticeId(bidNoticeId: Long): BidNoticeConstructionCapabilityLimitReadModel?
}

/** persistence 밖으로 jOOQ record를 노출하지 않는 공고별 제한 read model이다. */
data class BidNoticeConstructionCapabilityLimitReadModel(
    val bidNoticeId: Long,
    val limits: List<Item>,
) {
    /** 공개 query 변환에 필요한 current 제한 필드만 담는다. */
    data class Item(
        val groupNo: Int,
        val sequenceNo: Int,
        val rawIndustryName: String,
        val rawIndustryCode: String,
        val requiredAmountKrw: BigDecimal,
        val mappingStatus: BidNoticeConstructionCapabilityLimitMappingStatus,
        val matchedIndustryId: Long?,
        val matchedIndustryCode: String?,
        val matchedIndustryName: String?,
        val displaySubcategoryName: String?,
    ) {
        override fun toString(): String =
            "Item(groupNo=$groupNo, sequenceNo=$sequenceNo, mappingStatus=$mappingStatus, matched=${matchedIndustryId != null})"
    }

    override fun toString(): String = "BidNoticeConstructionCapabilityLimitReadModel(bidNoticeId=$bidNoticeId, limitCount=${limits.size})"
}
