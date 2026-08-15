package kr.co.mate.mate_api.adapter.input.web.bid.response

import io.swagger.v3.oas.annotations.media.Schema
import kr.co.mate.mate_api.application.port.input.bid.constructioncapability.BidNoticeConstructionCapabilityLimitResult
import kr.co.mate.mate_api.domain.bid.entity.BidNoticeConstructionCapabilityLimitMappingStatus
import java.math.BigDecimal

/** 공고 상세 화면에 공개하는 시공능력평가금액 제한 section이다. */
@Schema(description = "입찰공고 시공능력평가금액 제한 section")
data class BidNoticeConstructionCapabilityLimitResponse(
    @field:Schema(description = "backend 공고 ID", example = "42")
    val bidNoticeId: Long,
    @field:Schema(description = "공고 원문 그룹·순번 기준 시공능력 제한")
    val limits: List<Item>,
) {
    /** 내부 source payload와 mapping ID를 제외한 제한 항목이다. */
    data class Item(
        @field:Schema(description = "제한 그룹 번호", example = "1")
        val groupNo: Int,
        @field:Schema(description = "그룹 안 원문 순번", example = "1")
        val sequenceNo: Int,
        @field:Schema(description = "공고에 표시된 업종명", example = "토공사업")
        val rawIndustryName: String,
        @field:Schema(description = "공고에 표시된 업종 코드", example = "0045")
        val rawIndustryCode: String,
        @field:Schema(description = "요구 시공능력평가금액(원)", example = "1500000000")
        val requiredAmountKrw: BigDecimal,
        @field:Schema(description = "현재 업종 해석 상태", example = "OFFICIAL_SUCCESSOR")
        val mappingStatus: BidNoticeConstructionCapabilityLimitMappingStatus,
        @field:Schema(description = "확정적으로 연결된 현재 업종. 미해석이면 null", nullable = true)
        val matchedIndustry: MatchedIndustry?,
        @field:Schema(description = "공식 승계 규칙의 표시 세부 공종", example = "토공사", nullable = true)
        val displaySubcategoryName: String?,
    ) {
        override fun toString(): String =
            "Item(groupNo=$groupNo, sequenceNo=$sequenceNo, mappingStatus=$mappingStatus, matched=${matchedIndustry != null})"
    }

    /** 현재 업종 master의 공개 식별·표시 정보다. */
    data class MatchedIndustry(
        @field:Schema(description = "현재 업종 ID", example = "10")
        val id: Long,
        @field:Schema(description = "현재 업종 코드", example = "4989")
        val code: String,
        @field:Schema(description = "현재 업종명", example = "지반조성ㆍ포장공사업")
        val name: String,
    )

    override fun toString(): String = "BidNoticeConstructionCapabilityLimitResponse(bidNoticeId=$bidNoticeId, limitCount=${limits.size})"
}

/** application result를 내부 provenance가 없는 HTTP response로 변환한다. */
fun BidNoticeConstructionCapabilityLimitResult.toResponse(): BidNoticeConstructionCapabilityLimitResponse =
    BidNoticeConstructionCapabilityLimitResponse(
        bidNoticeId = bidNoticeId,
        limits =
            limits.map { limit ->
                BidNoticeConstructionCapabilityLimitResponse.Item(
                    groupNo = limit.groupNo,
                    sequenceNo = limit.sequenceNo,
                    rawIndustryName = limit.rawIndustryName,
                    rawIndustryCode = limit.rawIndustryCode,
                    requiredAmountKrw = limit.requiredAmountKrw,
                    mappingStatus = limit.mappingStatus,
                    matchedIndustry =
                        limit.matchedIndustry?.let {
                            BidNoticeConstructionCapabilityLimitResponse.MatchedIndustry(it.id, it.code, it.name)
                        },
                    displaySubcategoryName = limit.displaySubcategoryName,
                )
            },
    )
