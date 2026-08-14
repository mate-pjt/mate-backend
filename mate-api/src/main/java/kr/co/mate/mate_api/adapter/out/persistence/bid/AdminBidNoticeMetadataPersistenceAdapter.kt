package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeBaseAValueFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeBidResultFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeCoreCollectionFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeEnrichmentFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticePurchaseFactsReader
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import org.springframework.stereotype.Repository

/** 독립 reader의 현재 공고 facts를 page 단위 read model로 결합한다. */
@Repository
internal class AdminBidNoticeMetadataPersistenceAdapter(
    private val coreReader: AdminBidNoticeCoreCollectionFactsReader,
    private val enrichmentReader: AdminBidNoticeEnrichmentFactsReader,
    private val purchaseReader: AdminBidNoticePurchaseFactsReader,
    private val baseAValueReader: AdminBidNoticeBaseAValueFactsReader,
    private val bidResultReader: AdminBidNoticeBidResultFactsReader,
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
            AdminBidNoticeFactsReadModel(
                bidNoticeId = bidNoticeId,
                bidType = notice.bidType,
                noticePublishedAt = notice.noticePublishedAt,
                contractMethod = notice.contractMethod,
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
                regionMappingReviewCount = enrichment?.regionMappingReviewCount ?: 0,
                purchaseItemState = purchase?.state,
                baseAmountPublicationStatus = baseAValue?.baseAmountPublicationStatus,
                baseAmountSourceJobStatus = baseAValue?.baseAmountSourceJobStatus,
                aValueAcquisitionStatus = baseAValue?.aValueAcquisitionStatus,
                aValueSourceJobStatus = baseAValue?.aValueSourceJobStatus,
                bidResultState = bidResult?.state,
            )
        }
    }

    override fun findByBidNoticeId(bidNoticeId: Long): AdminBidNoticeFactsReadModel? = findByBidNoticeIds(setOf(bidNoticeId))[bidNoticeId]
}
