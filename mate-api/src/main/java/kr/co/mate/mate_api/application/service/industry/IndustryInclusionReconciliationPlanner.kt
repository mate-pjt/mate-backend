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
    /**
     * 검산한 게시 전체 원문과 업종을 기존 게시 identity에 조건부 저장할 명령으로 고정한다.
     * @param sources 공고순으로 정렬된 전체 선택 원문과 기존 게시 identity
     * @param industriesByNoticeId 모든 선택 원문을 합쳐 조립한 공고별 업종 목록
     * @return 기존 원문 집합까지 재확인한 뒤 저장할 명령
     * @throws IllegalArgumentException 공고 집합·정렬·업종 목록이 게시 계약과 일치하지 않는 경우
     */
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
                        expectedSelectedSourceCount = source.selectedSourceCount,
                        expectedSelectedSourcePayloadIds = source.selectedSourcePayloadIds,
                    )
                },
        )
    }
}

/** 현재 게시 전체를 재계산하기 위해 선택 원문과 전체 요구조건을 고정한 입력이다. */
data class IndustryInclusionReconciliationSource(
    val bidNoticeId: Long,
    val sourcePayloadId: Long,
    val collectionRunId: Long,
    val finalIndustryFingerprint: String?,
    val requirementIds: List<Long>,
    val selectedSourceCount: Int? = null,
    val selectedSourcePayloadIds: Set<Long> = setOf(sourcePayloadId),
) {
    init {
        require(selectedSourcePayloadIds.isNotEmpty() && sourcePayloadId in selectedSourcePayloadIds) {
            "게시 선택 원문 집합은 대표 원문을 포함해야 합니다."
        }
        require(selectedSourceCount == null || selectedSourceCount == selectedSourcePayloadIds.size) {
            "게시 선택 원문 수와 전체 집합이 일치해야 합니다."
        }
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
