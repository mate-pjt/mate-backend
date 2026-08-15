package kr.co.mate.mate_api.domain.bid.entity

import kr.co.mate.mate_api.domain.companyprofile.IndustryNameNormalizer
import kr.co.mate.mate_api.domain.companyprofile.IndustryReferenceTarget
import java.math.BigDecimal

/** 공고 원문 한 항목에서 원자적으로 검증한 시공능력평가금액 제한이다. */
data class BidNoticeConstructionCapabilityLimit(
    val groupNo: Int,
    val sequenceNo: Int,
    val rawEntry: String,
    val rawIndustryName: String,
    val rawIndustryCode: String,
    val requiredAmountKrw: BigDecimal,
    val mappingStatus: BidNoticeConstructionCapabilityLimitMappingStatus,
    val matchedIndustry: IndustryReferenceTarget?,
    val industryReferenceMappingId: Long?,
) {
    init {
        require(groupNo > 0) { "Construction capability limit group must be positive" }
        require(sequenceNo > 0) { "Construction capability limit sequence must be positive" }
        require(rawEntry.isNotBlank() && rawEntry.length <= MAX_RAW_ENTRY_LENGTH) {
            "Construction capability raw entry is invalid"
        }
        require(rawIndustryName.isNotBlank() && rawIndustryName.length <= MAX_INDUSTRY_NAME_LENGTH) {
            "Construction capability industry name is invalid"
        }
        require(rawIndustryCode.isNotBlank() && rawIndustryCode.length <= MAX_INDUSTRY_CODE_LENGTH) {
            "Construction capability industry code is invalid"
        }
        require(requiredAmountKrw.signum() >= 0 && requiredAmountKrw.stripTrailingZeros().scale() <= 0) {
            "Construction capability amount must be a non-negative integer"
        }
        require(requiredAmountKrw <= MAX_AMOUNT_KRW) { "Construction capability amount is too large" }
        require(mappingStatus.matches(matchedIndustry, industryReferenceMappingId)) {
            "Construction capability mapping status and provenance do not match"
        }
        require(hasValidCurrentSourceRelation()) {
            "Construction capability current mapping does not match its source value"
        }
    }

    /** current code/name 해석이 원문과 실제 master를 정확히 연결하는지 검증한다. */
    fun hasValidCurrentSourceRelation(): Boolean =
        when (mappingStatus) {
            BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_CODE -> matchedIndustry?.code == rawIndustryCode
            BidNoticeConstructionCapabilityLimitMappingStatus.CURRENT_NAME ->
                matchedIndustry != null &&
                    IndustryNameNormalizer.normalize(matchedIndustry.name) == IndustryNameNormalizer.normalize(rawIndustryName)
            BidNoticeConstructionCapabilityLimitMappingStatus.OFFICIAL_SUCCESSOR,
            BidNoticeConstructionCapabilityLimitMappingStatus.AMBIGUOUS,
            BidNoticeConstructionCapabilityLimitMappingStatus.UNMAPPED,
            -> true
        }

    override fun toString(): String =
        "BidNoticeConstructionCapabilityLimit(groupNo=$groupNo, sequenceNo=$sequenceNo, mappingStatus=$mappingStatus)"

    companion object {
        const val MAX_RAW_ENTRY_LENGTH = 1000
        const val MAX_INDUSTRY_NAME_LENGTH = 200
        const val MAX_INDUSTRY_CODE_LENGTH = 20
        val MAX_AMOUNT_KRW: BigDecimal = BigDecimal("99999999999999999999")
    }
}

/** 시공능력 제한 업종을 현재 master 또는 공식 승계 근거와 연결한 상태다. */
enum class BidNoticeConstructionCapabilityLimitMappingStatus {
    CURRENT_CODE,
    CURRENT_NAME,
    OFFICIAL_SUCCESSOR,
    AMBIGUOUS,
    UNMAPPED,
    ;

    /** 현재 업종과 공식 mapping ID가 상태별 provenance shape에 맞는지 검증한다. */
    fun matches(
        industry: IndustryReferenceTarget?,
        mappingId: Long?,
    ): Boolean =
        when (this) {
            CURRENT_CODE, CURRENT_NAME -> industry != null && mappingId == null
            OFFICIAL_SUCCESSOR -> industry != null && mappingId != null
            AMBIGUOUS, UNMAPPED -> industry == null && mappingId == null
        }
}
