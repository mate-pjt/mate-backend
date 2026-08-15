package kr.co.mate.mate_api.application.port.out.bid.bidnoticelist

import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceMappingReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.IndustryReferenceTargetReadModel

/** 공고 시공능력 업종 해석에 필요한 active current와 공식 승계 reference를 한 번에 읽는다. */
fun interface BidNoticeConstructionCapabilityIndustryReferencePort {
    fun load(): BidNoticeConstructionCapabilityIndustryReferenceData
}

/** 한 source payload 안의 모든 공고 제한을 동일한 reference snapshot으로 해석하기 위한 read model이다. */
data class BidNoticeConstructionCapabilityIndustryReferenceData(
    val currentIndustries: List<BidNoticeConstructionCapabilityCurrentIndustry>,
    val officialSuccessorMappings: List<IndustryReferenceMappingReadModel>,
) {
    companion object {
        val EMPTY = BidNoticeConstructionCapabilityIndustryReferenceData(emptyList(), emptyList())
    }
}

/** current industry target과 DB에 저장된 제한 정규화 이름을 함께 보존한다. */
data class BidNoticeConstructionCapabilityCurrentIndustry(
    val normalizedName: String,
    val target: IndustryReferenceTargetReadModel,
)
