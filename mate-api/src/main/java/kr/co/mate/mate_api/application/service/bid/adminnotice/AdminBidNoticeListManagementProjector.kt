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

/** 공고 facts와 기초금액 summary를 기존 관리자 목록 management 계약으로 투영한다. */
@Component
class AdminBidNoticeListManagementProjector(
    private val qualityProjector: AdminBidNoticeQualityProjector,
    private val actionPolicy: AdminBidNoticeActionPolicy,
    private val revisionPolicy: AdminBidNoticeRevisionPolicy,
) {
    /** 표시 행과 무관한 공고별 관리 상태를 한 번 계산한다. */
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
        )
    }
}
