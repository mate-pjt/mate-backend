package kr.co.mate.mate_api.application.port.out.bid.licenselimit.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustryReferenceStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeIndustrySource

/** 선택된 업종 제한 원문 한 벌에서 조립한 게시용 최종 업종 하나다. */
data class BidNoticeLicenseLimitFinalIndustry(
    val industryKey: String,
    val industryId: Long?,
    val industryCode: String?,
    val industryName: String,
    val mappedToMaster: Boolean,
    val referenceStatus: BidNoticeIndustryReferenceStatus,
    val sources: Set<BidNoticeIndustrySource>,
    val displayOrder: Int,
) {
    fun validate() {
        require(industryKey.isNotBlank() && industryName.isNotBlank()) { "최종 업종 key와 이름은 비어 있을 수 없습니다." }
        require(industryId == null || industryId > 0) { "최종 업종 master ID는 양수여야 합니다." }
        require(industryCode == null || industryCode.isNotBlank()) { "최종 업종 코드는 공백일 수 없습니다." }
        require(mappedToMaster == (industryId != null)) { "최종 업종 master 매핑 상태와 ID가 일치해야 합니다." }
        require(referenceStatus == BidNoticeIndustryReferenceStatus.ACTIVE || industryId == null) {
            "ACTIVE 이외 최종 업종은 master ID를 가질 수 없습니다."
        }
        require(referenceStatus != BidNoticeIndustryReferenceStatus.ACTIVE || industryId != null) {
            "ACTIVE 최종 업종에는 master ID가 필요합니다."
        }
        require(sources.isNotEmpty()) { "최종 업종에는 원천이 필요합니다." }
        require(displayOrder > 0) { "최종 업종 표시 순번은 양수여야 합니다." }
    }
}
