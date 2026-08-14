package kr.co.mate.mate_api.application.port.out.bid.adminnotice.result

import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

data class AdminBidNoticeFactsReadModel(
    val bidNoticeId: Long,
    val bidType: BidType,
    val noticePublishedAt: OffsetDateTime?,
    val contractMethod: ContractMethod?,
    val updatedAt: OffsetDateTime,
    val latestCollectionRunId: Long?,
    val latestCollectionRunStatus: NaraCollectionRunStatus?,
    val lastCollectedAt: OffsetDateTime?,
    val lastEnrichedAt: OffsetDateTime?,
    val currentRunOperationJobs: Map<NaraCollectionRunOperation, AdminBidNoticeCurrentOperationJobs>,
    val participationRegionStatus: BidNoticeEnrichmentStatus?,
    val licenseLimitStatus: BidNoticeEnrichmentStatus?,
    val regionMappingReviewCount: Int,
    val purchaseItemState: AdminBidNoticeCurrentFeatureState?,
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus?,
    val baseAmountSourceJobStatus: NaraSourcePayloadJobStatus?,
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus?,
    val aValueSourceJobStatus: NaraSourcePayloadJobStatus?,
    val bidResultState: AdminBidNoticeCurrentFeatureState?,
)

data class AdminBidNoticeCurrentOperationJobs(
    val totalCount: Int,
    val failedCount: Int,
    val partiallyProcessedCount: Int,
    val pendingCount: Int,
)

data class AdminBidNoticeCurrentFeatureState(
    val hasCurrentFailure: Boolean,
    val lastSourceJobStatus: NaraSourcePayloadJobStatus?,
)
