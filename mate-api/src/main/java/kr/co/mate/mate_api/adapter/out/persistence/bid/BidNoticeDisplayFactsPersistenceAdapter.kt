package kr.co.mate.mate_api.adapter.out.persistence.bid

import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeBaseAValueFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeCoreCollectionFacts
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeCoreCollectionFactsReader
import kr.co.mate.mate_api.adapter.out.persistence.bid.adminfacts.AdminBidNoticeEnrichmentFactsReader
import kr.co.mate.mate_api.application.port.out.bid.notice.BidNoticeDisplayFactsPort
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeDisplayFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime

/** 공개 공고 표시값에 필요한 최소 collection facts만 조합한다. */
@Repository
internal class BidNoticeDisplayFactsPersistenceAdapter(
    private val coreReader: AdminBidNoticeCoreCollectionFactsReader,
    private val enrichmentReader: AdminBidNoticeEnrichmentFactsReader,
    private val baseAValueReader: AdminBidNoticeBaseAValueFactsReader,
) : BidNoticeDisplayFactsPort {
    override fun findDisplayFactsByBidNoticeIds(bidNoticeIds: Set<Long>): Map<Long, BidNoticeDisplayFactsReadModel> {
        if (bidNoticeIds.isEmpty()) return emptyMap()
        val core = coreReader.read(bidNoticeIds)
        val enrichments = enrichmentReader.read(bidNoticeIds)
        val baseAValues = baseAValueReader.read(bidNoticeIds)
        return core.notices.mapValues { (bidNoticeId, notice) ->
            val latestRunId = core.latestRuns[bidNoticeId]?.id
            val enrichment = enrichments[bidNoticeId]
            val baseAValue = baseAValues[bidNoticeId]
            BidNoticeDisplayFactsReadModel(
                bidNoticeId = bidNoticeId,
                bidType = notice.bidType,
                estimatedPrice = notice.estimatedPrice,
                vatAmount = notice.vatAmount,
                pureConstructionCost = baseAValue?.pureConstructionCost,
                participationRegionCollectionFacts =
                    enrichmentCollectionFacts(
                        latestRunId,
                        core,
                        NaraCollectionRunOperation.PARTICIPATION_REGION,
                        enrichment?.participationRegionStatus,
                        enrichment?.participationRegionPublicationRunId,
                        enrichment?.participationRegionLastSuccessfulAt,
                    ),
                licenseLimitCollectionFacts =
                    enrichmentCollectionFacts(
                        latestRunId,
                        core,
                        NaraCollectionRunOperation.LICENSE_LIMIT,
                        enrichment?.licenseLimitStatus,
                        enrichment?.licenseLimitPublicationRunId,
                        enrichment?.licenseLimitLastSuccessfulAt,
                    ),
                baseAmountCollectionFacts = baseAValue?.baseAmountCollectionFacts ?: BidNoticeSectionCollectionFacts(false),
                aValueCollectionFacts = baseAValue?.aValueCollectionFacts ?: BidNoticeSectionCollectionFacts(false),
            )
        }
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
