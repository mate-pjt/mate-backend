package kr.co.mate.mate_api.application.port.out.bid.adminnotice.result

import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import java.time.OffsetDateTime

/** 관리자 목록과 상세를 만들기 위해 데이터베이스에서 읽은 공고의 사용자 공개 여부와 수집·품질 판단 자료다. */
data class AdminBidNoticeFactsReadModel(
    val bidNoticeId: Long,
    val bidType: BidType,
    val userPublished: Boolean = false,
    val noticePublishedAt: OffsetDateTime?,
    val contractMethod: ContractMethod?,
    val estimatedPrice: Long? = null,
    val vatAmount: Long? = null,
    val pureConstructionCost: Long? = null,
    val updatedAt: OffsetDateTime,
    val latestCollectionRunId: Long?,
    val latestCollectionRunStatus: NaraCollectionRunStatus?,
    val lastCollectedAt: OffsetDateTime?,
    val lastEnrichedAt: OffsetDateTime?,
    val currentRunOperationJobs: Map<NaraCollectionRunOperation, AdminBidNoticeCurrentOperationJobs>,
    val participationRegionStatus: BidNoticeEnrichmentStatus?,
    val licenseLimitStatus: BidNoticeEnrichmentStatus?,
    val participationRegionCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val licenseLimitCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val regionMappingReviewCount: Int,
    val purchaseItemState: AdminBidNoticeCurrentFeatureState?,
    val purchaseItemCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val baseAmountPublicationStatus: BidNoticeBaseAmountPublicationStatus?,
    val baseAmountSourceJobStatus: NaraSourcePayloadJobStatus?,
    val baseAmountCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val aValueAcquisitionStatus: BidNoticeAValueAcquisitionStatus?,
    val aValueSourceJobStatus: NaraSourcePayloadJobStatus?,
    val aValueCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val bidResultState: AdminBidNoticeCurrentFeatureState?,
    val bidResultCollectionFacts: BidNoticeSectionCollectionFacts = BidNoticeSectionCollectionFacts(false),
    val bidResultHasResults: Boolean = false,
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
