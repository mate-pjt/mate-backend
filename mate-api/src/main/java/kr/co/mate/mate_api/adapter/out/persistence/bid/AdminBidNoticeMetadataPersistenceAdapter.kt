package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeBaseAValueFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeCoreCollectionFacts
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeCoreCollectionFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeEnrichmentFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.purchaseitem.BidNoticePurchaseItemCollectionFacts
import kr.co.mate.mate_api.adapter.out.persistence.bid.purchaseitem.BidNoticePurchaseItemCollectionFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bidresult.BidNoticeResultCollectionFactsReader
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 관리자 화면에 필요한 공고 기본값, 사용자 공개 여부, 수집 상태와 마지막 정상 게시 정보를 공고별로 합친다. */
@Repository
internal class AdminBidNoticeMetadataPersistenceAdapter(
    private val coreReader: AdminBidNoticeCoreCollectionFactsReader,
    private val enrichmentReader: AdminBidNoticeEnrichmentFactsReader,
    private val purchaseReader: BidNoticePurchaseItemCollectionFactsReader,
    private val baseAValueReader: AdminBidNoticeBaseAValueFactsReader,
    private val bidResultReader: BidNoticeResultCollectionFactsReader,
) : AdminBidNoticeFactsPort {
    override fun findByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, AdminBidNoticeFactsReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()

        val core = coreReader.read(bidNoticeIds)
        val enrichments = enrichmentReader.read(bidNoticeIds)
        val purchases = purchaseReader.read(bidNoticeIds)
        val baseAValues = baseAValueReader.read(bidNoticeIds)
        val bidResults = bidResultReader.read(bidNoticeIds)

        return core.notices.mapValues { (bidNoticeId, notice) ->
            val latestRun = core.latestRuns[bidNoticeId]
            val enrichment = enrichments[bidNoticeId]
            val purchase = purchases[bidNoticeId]
            val baseAValue = baseAValues[bidNoticeId]
            val bidResult = bidResults[bidNoticeId]
            val runId = latestRun?.id
            AdminBidNoticeFactsReadModel(
                bidNoticeId = bidNoticeId,
                bidType = notice.bidType,
                userPublished = notice.userPublished,
                noticePublishedAt = notice.noticePublishedAt,
                contractMethod = notice.contractMethod,
                estimatedPrice = notice.estimatedPrice,
                vatAmount = notice.vatAmount,
                pureConstructionCost = baseAValue?.pureConstructionCost,
                updatedAt = notice.updatedAt,
                latestCollectionRunId = latestRun?.id,
                latestCollectionRunStatus = latestRun?.status,
                lastCollectedAt = core.lastCollectedAt[bidNoticeId],
                lastEnrichedAt =
                    listOfNotNull(
                        enrichment?.lastEnrichedAt,
                        purchase?.updatedAt,
                        baseAValue?.lastUpdatedAt,
                        bidResult?.updatedAt,
                    ).maxOrNull(),
                currentRunOperationJobs = latestRun?.let { core.currentRunJobs[it.id].orEmpty() }.orEmpty(),
                participationRegionStatus = enrichment?.participationRegionStatus,
                licenseLimitStatus = enrichment?.licenseLimitStatus,
                participationRegionCollectionFacts =
                    enrichmentCollectionFacts(
                        runId,
                        core,
                        NaraCollectionRunOperation.PARTICIPATION_REGION,
                        enrichment?.participationRegionStatus,
                        enrichment?.participationRegionPublicationRunId,
                        enrichment?.participationRegionLastSuccessfulAt,
                    ),
                licenseLimitCollectionFacts =
                    enrichmentCollectionFacts(
                        runId,
                        core,
                        NaraCollectionRunOperation.LICENSE_LIMIT,
                        enrichment?.licenseLimitStatus,
                        enrichment?.licenseLimitPublicationRunId,
                        enrichment?.licenseLimitLastSuccessfulAt,
                    ),
                regionMappingReviewCount = enrichment?.regionMappingReviewCount ?: 0,
                purchaseItemState =
                    purchase?.let {
                        AdminBidNoticeCurrentFeatureState(
                            it.hasCurrentFailure,
                            it.lastSourceJobStatus,
                        )
                    },
                purchaseItemCollectionFacts = purchaseCollectionFacts(runId, core, purchase),
                baseAmountPublicationStatus = baseAValue?.baseAmountPublicationStatus,
                baseAmountSourceJobStatus = baseAValue?.baseAmountSourceJobStatus,
                baseAmountCollectionFacts = baseAValue?.baseAmountCollectionFacts ?: BidNoticeSectionCollectionFacts(false),
                aValueAcquisitionStatus = baseAValue?.aValueAcquisitionStatus,
                aValueSourceJobStatus = baseAValue?.aValueSourceJobStatus,
                aValueCollectionFacts = baseAValue?.aValueCollectionFacts ?: BidNoticeSectionCollectionFacts(false),
                bidResultState =
                    bidResult?.let {
                        AdminBidNoticeCurrentFeatureState(
                            it.hasCurrentFailure,
                            it.lastSourceJobStatus,
                        )
                    },
                bidResultCollectionFacts = bidResult?.collectionFacts ?: BidNoticeSectionCollectionFacts(false),
                bidResultHasResults = bidResult?.hasResults ?: false,
            )
        }
    }

    override fun findByBidNoticeId(bidNoticeId: Long): AdminBidNoticeFactsReadModel? = findByBidNoticeIds(setOf(bidNoticeId))[bidNoticeId]

    /** 최근 구매품목 수집 요청과 같은 수집 실행의 작업 상태만 합치며, 요청 이력이 없으면 미요청으로 남긴다. */
    private fun purchaseCollectionFacts(
        latestRunId: Long?,
        core: AdminBidNoticeCoreCollectionFacts,
        purchase: BidNoticePurchaseItemCollectionFacts?,
    ): BidNoticeSectionCollectionFacts {
        if (purchase == null) return BidNoticeSectionCollectionFacts(false)
        val operationStatus =
            latestRunId
                ?.takeIf { it == purchase.latestTargetCollectionRunId }
                ?.let { core.currentRunOperations[it]?.get(NaraCollectionRunOperation.PURCHASE_ITEM)?.status }
        return purchase.collectionFacts.copy(operationStatus = operationStatus)
    }

    private fun enrichmentCollectionFacts(
        latestRunId: Long?,
        core: AdminBidNoticeCoreCollectionFacts,
        operation: NaraCollectionRunOperation,
        attemptStatus: BidNoticeEnrichmentStatus?,
        publicationRunId: Long?,
        publishedAt: OffsetDateTime?,
    ): BidNoticeSectionCollectionFacts {
        val operationFacts = latestRunId?.let { core.currentRunOperations[it]?.get(operation) }
        val jobs = latestRunId?.let { core.currentRunJobs[it]?.get(operation) }
        val jobStatus =
            when {
                jobs == null -> null
                jobs.failedCount == jobs.totalCount && jobs.totalCount > 0 -> NaraSourcePayloadJobStatus.FAILED
                jobs.failedCount > 0 || jobs.partiallyProcessedCount > 0 -> NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED
                jobs.pendingCount > 0 -> NaraSourcePayloadJobStatus.RECEIVED
                jobs.totalCount > 0 -> NaraSourcePayloadJobStatus.PROCESSED
                else -> null
            }
        return BidNoticeSectionCollectionFacts(
            requestExists = operationFacts != null,
            operationStatus = operationFacts?.status,
            sourceJobStatus = jobStatus,
            contentStatus = attemptStatus,
            currentAttemptMatchesContent = latestRunId != null && latestRunId == publicationRunId,
            lastAttemptedAt = operationFacts?.updatedAt,
            lastSuccessfulAt = publishedAt,
            sourceVersionAt = null,
        )
    }
}
