package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentOperationJobs
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountPublicationStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.ContractMethod
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class AdminBidNoticeQualityProjectorTest {
    private val projector = AdminBidNoticeQualityProjector()

    @Test
    @DisplayName("보강 결과가 제한 없음이면 업종과 지역을 미완료로 분류하지 않는다")
    fun project_noRowsEnrichments_doesNotReportPendingIssues() {
        val projection =
            projector.project(
                healthyFacts(
                    participationRegionStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                    licenseLimitStatus = BidNoticeEnrichmentStatus.NO_ROWS,
                ),
            )

        assertThat(projection.status).isEqualTo(AdminBidNoticeDataQualityStatus.HEALTHY)
        assertThat(projection.issues).isEmpty()
    }

    @Test
    @DisplayName("보강 수집 전과 수집 실패를 서로 다른 이슈와 상태로 분류한다")
    fun project_unknownAndFailedEnrichments_distinguishesIncompleteFromFailure() {
        val pending =
            projector.project(
                healthyFacts(
                    participationRegionStatus = BidNoticeEnrichmentStatus.UNKNOWN,
                    licenseLimitStatus = BidNoticeEnrichmentStatus.UNKNOWN,
                ),
            )
        val failed =
            projector.project(
                healthyFacts(
                    participationRegionStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                    licenseLimitStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                ),
            )

        assertThat(pending.status).isEqualTo(AdminBidNoticeDataQualityStatus.INCOMPLETE)
        assertThat(pending.issues.map { it.code })
            .containsExactlyInAnyOrder(
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_PENDING,
                AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_PENDING,
            )
        assertThat(failed.status).isEqualTo(AdminBidNoticeDataQualityStatus.COLLECTION_FAILED)
        assertThat(failed.issues.map { it.code })
            .containsExactlyInAnyOrder(
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_FETCH_FAILED,
                AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_FETCH_FAILED,
            )
    }

    @Test
    @DisplayName("실패와 검토 이슈가 함께 있으면 실패 상태가 우선한다")
    fun project_failureAndReviewIssue_prefersCollectionFailed() {
        val projection =
            projector.project(
                healthyFacts(
                    participationRegionStatus = BidNoticeEnrichmentStatus.FETCH_FAILED,
                    regionMappingReviewCount = 1,
                ),
            )

        assertThat(projection.status).isEqualTo(AdminBidNoticeDataQualityStatus.COLLECTION_FAILED)
        assertThat(projection.issues.map { it.code })
            .contains(
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_FETCH_FAILED,
                AdminBidNoticeQualityIssueCode.REGION_MAPPING_REVIEW_REQUIRED,
            )
    }

    @Test
    @DisplayName("일부 처리와 운영자 검토 이슈가 함께 있으면 검토 필요 상태가 우선한다")
    fun project_partialProcessingAndReviewIssue_returnsActionRequired() {
        val projection =
            projector.project(
                healthyFacts(regionMappingReviewCount = 1).copy(
                    currentRunOperationJobs =
                        CURRENT_OPERATIONS.associateWith { operation ->
                            AdminBidNoticeCurrentOperationJobs(
                                totalCount = 2,
                                failedCount = 0,
                                partiallyProcessedCount = if (operation == NaraCollectionRunOperation.BID_NOTICE_LIST) 1 else 0,
                                pendingCount = 0,
                            )
                        },
                ),
            )

        assertThat(projection.status).isEqualTo(AdminBidNoticeDataQualityStatus.ACTION_REQUIRED)
        assertThat(projection.issues.map { it.code })
            .containsExactlyInAnyOrder(
                AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED,
                AdminBidNoticeQualityIssueCode.REGION_MAPPING_REVIEW_REQUIRED,
            )
    }

    @Test
    @DisplayName("현재 수집 작업의 실패가 있으면 검토 이슈보다 수집 실패를 우선한다")
    fun project_currentRunJobFailure_returnsCollectionFailed() {
        val projection =
            projector.project(
                healthyFacts(regionMappingReviewCount = 1).copy(
                    currentRunOperationJobs =
                        CURRENT_OPERATIONS.associateWith { operation ->
                            AdminBidNoticeCurrentOperationJobs(
                                totalCount = 1,
                                failedCount = if (operation == NaraCollectionRunOperation.BID_NOTICE_LIST) 1 else 0,
                                partiallyProcessedCount = 0,
                                pendingCount = 0,
                            )
                        },
                ),
            )

        assertThat(projection.status).isEqualTo(AdminBidNoticeDataQualityStatus.COLLECTION_FAILED)
        assertThat(projection.issues.map { it.code })
            .contains(
                AdminBidNoticeQualityIssueCode.SOURCE_JOB_FAILED,
                AdminBidNoticeQualityIssueCode.REGION_MAPPING_REVIEW_REQUIRED,
            )
    }

    @Test
    @DisplayName("최신 Collection Run이 최종 실패면 개별 Job 실패가 없어도 수집 실패로 분류한다")
    fun project_failedLatestCollectionRun_returnsCollectionFailed() {
        listOf(NaraCollectionRunStatus.FAILED, NaraCollectionRunStatus.PARTIALLY_FAILED).forEach { runStatus ->
            val projection = projector.project(healthyFacts().copy(latestCollectionRunStatus = runStatus))

            assertThat(projection.status).isEqualTo(AdminBidNoticeDataQualityStatus.COLLECTION_FAILED)
            assertThat(projection.issues.map { it.code })
                .containsExactly(AdminBidNoticeQualityIssueCode.COLLECTION_RUN_ATTENTION_REQUIRED)
        }
    }

    private fun healthyFacts(
        participationRegionStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
        licenseLimitStatus: BidNoticeEnrichmentStatus = BidNoticeEnrichmentStatus.HAS_ROWS,
        regionMappingReviewCount: Int = 0,
    ): AdminBidNoticeFactsReadModel =
        AdminBidNoticeFactsReadModel(
            bidNoticeId = 1L,
            bidType = BidType.CONSTRUCTION,
            noticePublishedAt = NOW,
            contractMethod = ContractMethod.GENERAL,
            updatedAt = NOW,
            latestCollectionRunId = 10L,
            latestCollectionRunStatus = NaraCollectionRunStatus.COMPLETED,
            lastCollectedAt = NOW,
            lastEnrichedAt = NOW,
            currentRunOperationJobs =
                CURRENT_OPERATIONS.associateWith {
                    AdminBidNoticeCurrentOperationJobs(
                        totalCount = 1,
                        failedCount = 0,
                        partiallyProcessedCount = 0,
                        pendingCount = 0,
                    )
                },
            participationRegionStatus = participationRegionStatus,
            licenseLimitStatus = licenseLimitStatus,
            regionMappingReviewCount = regionMappingReviewCount,
            purchaseItemState = null,
            baseAmountPublicationStatus = BidNoticeBaseAmountPublicationStatus.PUBLISHED,
            baseAmountSourceJobStatus = null,
            aValueAcquisitionStatus = BidNoticeAValueAcquisitionStatus.PUBLISHED,
            aValueSourceJobStatus = null,
            bidResultState = null,
        )

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-13T10:00:00+09:00")
        val CURRENT_OPERATIONS =
            setOf(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
            )
    }
}
