package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeBaseAmountSummaryResult
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionReasonCode
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionFreshness
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeValueAvailability
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentOperationJobs
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.port.out.bid.notice.result.BidNoticeSectionCollectionFacts
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountScope
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AdminBidNoticeListManagementProjectorTest {
    private val projector =
        AdminBidNoticeListManagementProjector(
            AdminBidNoticeQualityProjector(),
            AdminBidNoticeActionPolicy(),
            AdminBidNoticeRevisionPolicy(),
        )

    @Test
    fun `management는 row 없이 공고 summary와 기존 display state를 투영한다`() {
        val result = projector.project(facts(), summary())

        assertThat(result.scope).isEqualTo(BidNoticeBaseAmountScope.CLASSIFICATION)
        assertThat(result.knownClassificationCount).isEqualTo(2)
        assertThat(result.providedValueCount).isEqualTo(1)
        assertThat(result.minBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.maxBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.classificationCatalogAvailability).isEqualTo(BidNoticeValueAvailability.PROVIDED)
        assertThat(result.displayState.baseAmount.status).isEqualTo(BidNoticeSectionCollectionStatus.SUCCEEDED)
        assertThat(result.displayState.baseAmount.freshness).isEqualTo(BidNoticeSectionFreshness.CURRENT)
        assertThat(result.dataQualityStatus.name).isEqualTo("HEALTHY")
        assertThat(result.userPublished).isTrue()
        assertThat(result.revision).isEqualTo("17:${AT.toInstant().toEpochMilli()}")
    }

    @Test
    fun `구매품목 operation 중 source Job이 먼저 완료돼도 management는 처리 중으로 투영한다`() {
        val runningPurchaseFacts =
            BidNoticeSectionCollectionFacts(
                requestExists = true,
                operationStatus = NaraCollectionRunOperationStatus.RUNNING,
                sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            )

        val result =
            projector.project(
                facts().copy(purchaseItemCollectionFacts = runningPurchaseFacts),
                summary(),
            )

        assertThat(result.displayState.purchaseItem.status).isEqualTo(BidNoticeSectionCollectionStatus.PROCESSING)
        assertThat(result.displayState.purchaseItem.reasonCode)
            .isEqualTo(BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING)
    }

    @Test
    fun `현재 기초금액 실패는 이전 summary를 지우지 않고 stale management로 표시한다`() {
        val failedFacts =
            facts().copy(
                baseAmountSourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.FAILED,
                        lastAttemptedAt = AT,
                        lastSuccessfulAt = AT.minusDays(1),
                    ),
            )

        val result = projector.project(failedFacts, summary())

        assertThat(result.singleBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.displayState.baseAmount.status).isEqualTo(BidNoticeSectionCollectionStatus.FAILED)
        assertThat(result.displayState.baseAmount.reasonCode)
            .isEqualTo(BidNoticeSectionCollectionReasonCode.SOURCE_PROCESSING_FAILED)
        assertThat(result.displayState.baseAmount.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
    }

    @Test
    fun `현재 기초금액 부분 실패도 확인된 summary를 보존하고 stale로 표시한다`() {
        val partiallyFailedFacts =
            facts().copy(
                baseAmountSourceJobStatus = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                baseAmountCollectionFacts =
                    BidNoticeSectionCollectionFacts(
                        requestExists = true,
                        sourceJobStatus = NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED,
                        lastAttemptedAt = AT,
                        lastSuccessfulAt = AT.minusDays(1),
                    ),
            )

        val result = projector.project(partiallyFailedFacts, summary())

        assertThat(result.knownClassificationCount).isEqualTo(2)
        assertThat(result.singleBaseAmount).isEqualTo(100L.toBigDecimal())
        assertThat(result.displayState.baseAmount.status).isEqualTo(BidNoticeSectionCollectionStatus.PARTIALLY_FAILED)
        assertThat(result.displayState.baseAmount.reasonCode)
            .isEqualTo(BidNoticeSectionCollectionReasonCode.ITEM_PROCESSING_PARTIALLY_FAILED)
        assertThat(result.displayState.baseAmount.freshness).isEqualTo(BidNoticeSectionFreshness.STALE)
    }

    private fun summary() =
        AdminBidNoticeBaseAmountSummaryResult(
            scope = BidNoticeBaseAmountScope.CLASSIFICATION,
            knownClassificationCount = 2,
            providedValueCount = 1,
            minBaseAmount = 100L.toBigDecimal(),
            maxBaseAmount = 100L.toBigDecimal(),
            singleBaseAmount = 100L.toBigDecimal(),
            lastCompleteSnapshotAt = AT.minusDays(1),
            classificationCatalogAvailability = BidNoticeValueAvailability.PROVIDED,
        )

    private fun facts(): AdminBidNoticeFactsReadModel {
        val collectionFacts =
            BidNoticeSectionCollectionFacts(
                requestExists = true,
                sourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
                currentAttemptMatchesContent = true,
                lastAttemptedAt = AT,
                lastSuccessfulAt = AT,
            )
        val enrichmentFacts = collectionFacts.copy(contentStatus = BidNoticeEnrichmentStatus.HAS_ROWS)
        val jobs = AdminBidNoticeCurrentOperationJobs(1, 0, 0, 0)
        return AdminBidNoticeFactsReadModel(
            bidNoticeId = 17L,
            bidType = BidType.GOODS,
            userPublished = true,
            noticePublishedAt = AT.minusDays(2),
            contractMethod = ContractMethod.GENERAL,
            estimatedPrice = 100L,
            vatAmount = 10L,
            updatedAt = AT,
            latestCollectionRunId = 900L,
            latestCollectionRunStatus = NaraCollectionRunStatus.COMPLETED,
            lastCollectedAt = AT.minusHours(2),
            lastEnrichedAt = AT.minusHours(1),
            currentRunOperationJobs = NaraCollectionRunOperation.entries.associateWith { jobs },
            participationRegionStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
            licenseLimitStatus = BidNoticeEnrichmentStatus.NO_ROWS,
            participationRegionCollectionFacts = enrichmentFacts,
            licenseLimitCollectionFacts = enrichmentFacts.copy(contentStatus = BidNoticeEnrichmentStatus.NO_ROWS),
            regionMappingReviewCount = 0,
            purchaseItemState = AdminBidNoticeCurrentFeatureState(false, NaraSourcePayloadJobStatus.PROCESSED),
            purchaseItemCollectionFacts = enrichmentFacts,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmountSourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            baseAmountCollectionFacts = collectionFacts,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            aValueSourceJobStatus = NaraSourcePayloadJobStatus.PROCESSED,
            aValueCollectionFacts = collectionFacts,
            bidResultState = AdminBidNoticeCurrentFeatureState(false, NaraSourcePayloadJobStatus.PROCESSED),
            bidResultCollectionFacts = collectionFacts,
            bidResultHasResults = true,
        )
    }

    private companion object {
        val AT: OffsetDateTime = OffsetDateTime.parse("2026-08-14T09:00:00+09:00")
    }
}
