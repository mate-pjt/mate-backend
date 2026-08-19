package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeCompactDisplayStateResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListItemResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListMetadataResult
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeListResult
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.baseamount.AdminBidNoticeBaseAmountSummaryPort
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeQueryPort
import kr.co.mate.mate_api.application.service.bid.BidNoticeDisplayMetadataPolicy
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.BidNoticeResultDisplayPolicy
import kr.co.mate.mate_api.application.service.bid.purchaseitem.BidNoticePurchaseItemDisplayPolicy
import kr.co.mate.mate_api.application.service.bid.toListResult
import kr.co.mate.mate_api.application.service.bid.toPageQuery
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AdminBidNoticeListQueryService(
    private val bidNoticeQueryPort: BidNoticeQueryPort,
    private val factsPort: AdminBidNoticeFactsPort,
    private val baseAmountSummaryPort: AdminBidNoticeBaseAmountSummaryPort,
    private val baseAmountSummaryProjector: AdminBidNoticeBaseAmountSummaryProjector,
    private val qualityProjector: AdminBidNoticeQualityProjector,
    private val actionPolicy: AdminBidNoticeActionPolicy,
    private val revisionPolicy: AdminBidNoticeRevisionPolicy,
    private val clock: Clock,
) : AdminBidNoticeListQueryUseCase {
    override fun getBidNotices(query: AdminBidNoticeListQuery): AdminBidNoticeListResult {
        val publicResult =
            bidNoticeQueryPort
                .findPage(
                    query.publicQuery
                        .toPageQuery(OffsetDateTime.now(clock))
                        .copy(adminQuery = query),
                ).toListResult()
        if (publicResult.items.isEmpty()) {
            return AdminBidNoticeListResult(emptyList(), publicResult.page, publicResult.size, publicResult.totalElements)
        }

        val bidNoticeIds = publicResult.items.map { it.id }.toSet()
        val factsById = factsPort.findByBidNoticeIds(bidNoticeIds)
        val baseAmountSummaries = baseAmountSummaryPort.findByBidNoticeIds(bidNoticeIds)
        val items =
            publicResult.items.map { notice ->
                val facts =
                    factsById[notice.id]
                        ?: consistencyError("공개 목록의 active 공고 facts가 없습니다. bidNoticeId=${notice.id}")
                val quality = qualityProjector.project(facts)
                val baseAmountSummaryFacts =
                    baseAmountSummaries[notice.id]
                        ?: consistencyError("관리자 목록의 기초금액 summary가 없습니다. bidNoticeId=${notice.id}")
                if (baseAmountSummaryFacts.bidType != notice.bidType || baseAmountSummaryFacts.bidType != facts.bidType) {
                    consistencyError("관리자 목록의 공고 유형과 기초금액 summary가 일치하지 않습니다. bidNoticeId=${notice.id}")
                }
                val baseAmountSummary = baseAmountSummaryProjector.project(baseAmountSummaryFacts)
                val baseAmountCollectionState = BidNoticeSectionCollectionPolicy.project(facts.baseAmountCollectionFacts)
                val purchaseItemCollectionState =
                    BidNoticeSectionCollectionPolicy.projectEnrichment(facts.purchaseItemCollectionFacts)
                val bidResultDisplay = BidNoticeResultDisplayPolicy.project(facts.bidResultCollectionFacts, facts.bidResultHasResults)
                AdminBidNoticeListItemResult(
                    notice = notice,
                    admin =
                        AdminBidNoticeListMetadataResult(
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
                                    participationRegion =
                                        BidNoticeSectionCollectionPolicy.projectEnrichment(facts.participationRegionDisplayFacts()),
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
                        ),
                )
            }
        return AdminBidNoticeListResult(items, publicResult.page, publicResult.size, publicResult.totalElements)
    }

    private fun consistencyError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
