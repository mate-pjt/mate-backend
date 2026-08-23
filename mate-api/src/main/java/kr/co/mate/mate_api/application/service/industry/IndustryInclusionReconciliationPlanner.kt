package kr.co.mate.mate_api.application.service.industry

import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreCommand
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.command.BidNoticeLicenseLimitReconciliationStoreEntry
import kr.co.mate.mate_api.application.port.out.bid.licenselimit.result.BidNoticeLicenseLimitFinalIndustry
import kr.co.mate.mate_api.application.service.bid.restriction.BidNoticeLicenseLimitFinalIndustryFingerprint
import org.springframework.stereotype.Component

/** 현재 게시 원문의 전체 표시 업종을 검증하고 원자 교체용 계획으로 고정한다. */
@Component
class IndustryInclusionReconciliationPlanner(
    private val fingerprint: BidNoticeLicenseLimitFinalIndustryFingerprint,
) {
    fun plan(
        sources: List<IndustryInclusionReconciliationSource>,
        industriesByNoticeId: Map<Long, List<BidNoticeLicenseLimitFinalIndustry>>,
    ): BidNoticeLicenseLimitReconciliationStoreCommand {
        require(sources.isNotEmpty()) { "업종 관계 재계산 원문은 비어 있을 수 없습니다." }
        val sourceIds = sources.map(IndustryInclusionReconciliationSource::bidNoticeId)
        require(sourceIds == sourceIds.sorted() && sourceIds.distinct().size == sourceIds.size) {
            "업종 관계 재계산 원문은 공고 ID 오름차순의 유일한 집합이어야 합니다."
        }
        require(industriesByNoticeId.keys == sourceIds.toSet()) {
            "업종 관계 재계산 원문과 최종 업종 공고 집합이 일치해야 합니다."
        }
        return BidNoticeLicenseLimitReconciliationStoreCommand(
            entries =
                sources.map { source ->
                    val industries = industriesByNoticeId.getValue(source.bidNoticeId)
                    require(industries.isNotEmpty()) {
                        "HAS_ROWS 업종 게시 결과는 빈 최종 업종으로 재계산할 수 없습니다. bidNoticeId=${source.bidNoticeId}"
                    }
                    require(industries.map(BidNoticeLicenseLimitFinalIndustry::displayOrder) == (1..industries.size).toList()) {
                        "최종 업종 표시 순번은 1부터 연속이어야 합니다. bidNoticeId=${source.bidNoticeId}"
                    }
                    BidNoticeLicenseLimitReconciliationStoreEntry(
                        bidNoticeId = source.bidNoticeId,
                        expectedSourcePayloadId = source.sourcePayloadId,
                        expectedCollectionRunId = source.collectionRunId,
                        expectedFinalIndustryFingerprint = source.finalIndustryFingerprint,
                        industries = industries,
                        finalIndustryFingerprint = fingerprint.calculate(industries),
                    )
                },
        )
    }
}

data class IndustryInclusionReconciliationSource(
    val bidNoticeId: Long,
    val sourcePayloadId: Long,
    val collectionRunId: Long,
    val finalIndustryFingerprint: String?,
    val requirementIds: List<Long>,
) {
    init {
        require(bidNoticeId > 0 && sourcePayloadId > 0 && collectionRunId > 0) {
            "업종 관계 재계산 게시 identity는 양수여야 합니다."
        }
        require(requirementIds.isNotEmpty() && requirementIds == requirementIds.distinct().sorted() && requirementIds.all { it > 0 }) {
            "업종 관계 재계산 요구조건은 양수 ID의 정렬된 유일한 전체 집합이어야 합니다."
        }
        require(finalIndustryFingerprint == null || finalIndustryFingerprint.length == 64) {
            "기존 최종 업종 fingerprint는 null 또는 SHA-256이어야 합니다."
        }
    }
}
