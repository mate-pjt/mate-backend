package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeBaseAmountSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeCompactDisplayStateResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListMetadataResult
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.service.bid.BidNoticeDisplayMetadataPolicy
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDisplayPolicy
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemDisplayPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import org.springframework.stereotype.Component

/** 공고의 실제 저장 상태와 기초금액 요약을 관리자 목록에 표시할 정보로 정리한다. */
@Component
class AdminBidNoticeListManagementProjector(
    private val qualityProjector: AdminBidNoticeQualityProjector,
    private val actionPolicy: AdminBidNoticeActionPolicy,
    private val revisionPolicy: AdminBidNoticeRevisionPolicy,
) {
    /**
     * 같은 공고가 분류별로 여러 행에 나타나도 공고별 사용자 공개·수집·품질 정보는 한 번만 계산한다.
     *
     * @param facts 공고의 사용자 공개 여부와 현재 수집·품질 판단 자료
     * @param baseAmountSummary 공고 또는 분류별 기초금액 제공 건수와 범위
     * @return 관리자 목록의 모든 분류 행이 함께 사용할 공고별 관리 정보
     */
    fun project(
        facts: AdminBidNoticeFactsReadModel,
        baseAmountSummary: AdminBidNoticeBaseAmountSummaryResult,
    ): AdminBidNoticeListMetadataResult {
        val quality = qualityProjector.project(facts)
        val baseAmountCollectionState = BidNoticeSectionCollectionPolicy.project(facts.baseAmountCollectionFacts)
        val purchaseItemCollectionState = BidNoticeSectionCollectionPolicy.projectEnrichment(facts.purchaseItemCollectionFacts)
        val bidResultDisplay = BidNoticeResultDisplayPolicy.project(facts.bidResultCollectionFacts, facts.bidResultHasResults)
        return AdminBidNoticeListMetadataResult(
            scope = baseAmountSummary.scope,
            knownClassificationCount = baseAmountSummary.knownClassificationCount,
            providedValueCount = baseAmountSummary.providedValueCount,
            minBaseAmount = baseAmountSummary.minBaseAmount,
            maxBaseAmount = baseAmountSummary.maxBaseAmount,
            singleBaseAmount = baseAmountSummary.singleBaseAmount,
            lastCompleteSnapshotAt = baseAmountSummary.lastCompleteSnapshotAt,
            classificationCatalogAvailability = baseAmountSummary.classificationCatalogAvailability,
            licenseLimitStatus = facts.licenseLimitStatus ?: BidNoticeEnrichmentStatus.UNKNOWN,
            displayState =
                AdminBidNoticeCompactDisplayStateResult(
                    licenseLimit = BidNoticeSectionCollectionPolicy.projectEnrichment(facts.licenseLimitDisplayFacts()),
                    participationRegion = BidNoticeSectionCollectionPolicy.projectEnrichment(facts.participationRegionDisplayFacts()),
                    baseAmount = baseAmountCollectionState,
                    aValue = BidNoticeSectionCollectionPolicy.project(facts.aValueCollectionFacts),
                    purchaseItem = purchaseItemCollectionState,
                    purchaseItemStatus =
                        BidNoticePurchaseItemDisplayPolicy.contentStatus(
                            purchaseItemCollectionState.status,
                            facts.purchaseItemCollectionFacts.contentStatus,
                        ),
                    bidResult = bidResultDisplay.collectionState,
                    bidResultCompleteness = bidResultDisplay.completeness,
                    projectAmountAvailability =
                        BidNoticeDisplayMetadataPolicy.projectAmountAvailability(
                            facts.estimatedPrice != null,
                            facts.vatAmount != null,
                        ),
                    pureConstructionCostAvailability =
                        BidNoticeDisplayMetadataPolicy.pureConstructionCostAvailability(
                            facts.bidType,
                            baseAmountCollectionState.status,
                            facts.pureConstructionCost != null,
                        ),
                ),
            dataQualityStatus = quality.status,
            qualityIssueCount = quality.issues.size,
            qualityIssueCodes = quality.issues.map { it.code },
            latestCollectionRunId = facts.latestCollectionRunId,
            lastCollectedAt = facts.lastCollectedAt,
            lastEnrichedAt = facts.lastEnrichedAt,
            updatedAt = facts.updatedAt,
            revision = revisionPolicy.create(facts.bidNoticeId, facts.updatedAt),
            exclusionStatus = AdminBidNoticeExclusionStatus.INCLUDED,
            availableActions = actionPolicy.availableActions(facts.bidType),
            userPublished = facts.userPublished,
        )
    }
}
