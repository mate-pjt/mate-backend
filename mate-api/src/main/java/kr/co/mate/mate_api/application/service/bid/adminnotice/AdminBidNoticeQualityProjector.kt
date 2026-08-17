package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeDataQualityStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssue
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityIssueCode
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualitySeverity
import kr.co.mate.mate_api.application.port.input.bid.display.BidNoticeSectionCollectionStatus
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeCurrentFeatureState
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.result.AdminBidNoticeFactsReadModel
import kr.co.mate.mate_api.application.service.bid.BidNoticeSectionCollectionPolicy
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueAcquisitionStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.NaraCollectionRunStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import org.springframework.stereotype.Component

data class AdminBidNoticeQualityProjection(
    val status: AdminBidNoticeDataQualityStatus,
    val issues: List<AdminBidNoticeQualityIssue>,
)

/** 현재 유효한 공고 facts만으로 품질 상태와 이슈를 계산한다. */
@Component
class AdminBidNoticeQualityProjector {
    fun project(facts: AdminBidNoticeFactsReadModel): AdminBidNoticeQualityProjection {
        val issueCodes = linkedSetOf<AdminBidNoticeQualityIssueCode>()
        var hasCurrentCollectionFailure = false

        if (facts.latestCollectionRunId == null) {
            issueCodes += AdminBidNoticeQualityIssueCode.COLLECTION_RUN_ATTENTION_REQUIRED
        } else {
            if (facts.latestCollectionRunStatus in setOf(NaraCollectionRunStatus.FAILED, NaraCollectionRunStatus.PARTIALLY_FAILED)) {
                issueCodes += AdminBidNoticeQualityIssueCode.COLLECTION_RUN_ATTENTION_REQUIRED
                hasCurrentCollectionFailure = true
            }
            CURRENT_RUN_OPERATIONS.forEach { operation ->
                val jobs = facts.currentRunOperationJobs[operation]
                if (jobs == null || jobs.totalCount == 0) {
                    issueCodes += operation.pendingIssueCode()
                } else {
                    if (jobs.failedCount > 0) {
                        issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_FAILED
                        hasCurrentCollectionFailure = true
                    }
                    if (jobs.partiallyProcessedCount > 0) {
                        issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED
                    }
                    if (jobs.pendingCount > 0) issueCodes += operation.pendingIssueCode()
                }
            }
        }

        when (BidNoticeSectionCollectionPolicy.projectEnrichment(facts.participationRegionDisplayFacts()).status) {
            BidNoticeSectionCollectionStatus.FAILED -> {
                issueCodes += AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_FETCH_FAILED
                hasCurrentCollectionFailure = true
            }
            BidNoticeSectionCollectionStatus.PARTIALLY_FAILED ->
                issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED
            BidNoticeSectionCollectionStatus.NOT_REQUESTED,
            BidNoticeSectionCollectionStatus.PENDING,
            BidNoticeSectionCollectionStatus.PROCESSING,
            ->
                issueCodes += AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_PENDING
            BidNoticeSectionCollectionStatus.SUCCEEDED -> Unit
        }
        when (BidNoticeSectionCollectionPolicy.projectEnrichment(facts.licenseLimitDisplayFacts()).status) {
            BidNoticeSectionCollectionStatus.FAILED -> {
                issueCodes += AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_FETCH_FAILED
                hasCurrentCollectionFailure = true
            }
            BidNoticeSectionCollectionStatus.PARTIALLY_FAILED ->
                issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED
            BidNoticeSectionCollectionStatus.NOT_REQUESTED,
            BidNoticeSectionCollectionStatus.PENDING,
            BidNoticeSectionCollectionStatus.PROCESSING,
            ->
                issueCodes += AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_PENDING
            BidNoticeSectionCollectionStatus.SUCCEEDED -> Unit
        }
        if (facts.regionMappingReviewCount > 0) {
            issueCodes += AdminBidNoticeQualityIssueCode.REGION_MAPPING_REVIEW_REQUIRED
        }
        if (facts.aValueAcquisitionStatus == BidNoticeAValueAcquisitionStatus.RECONCILIATION_REQUIRED) {
            issueCodes += AdminBidNoticeQualityIssueCode.A_VALUE_RECONCILIATION_REQUIRED
        }
        if (facts.noticePublishedAt == null) issueCodes += AdminBidNoticeQualityIssueCode.NOTICE_PUBLISHED_AT_MISSING
        if (facts.contractMethod == null) issueCodes += AdminBidNoticeQualityIssueCode.CONTRACT_METHOD_MISSING

        if (facts.bidType in setOf(BidType.GOODS, BidType.SERVICE)) {
            hasCurrentCollectionFailure =
                projectCurrentFeature(facts.purchaseItemState, issueCodes) ||
                hasCurrentCollectionFailure
        }
        hasCurrentCollectionFailure =
            projectCurrentSourceJob(
                sourceJobStatus = facts.baseAmountSourceJobStatus,
                issueCodes = issueCodes,
            ) ||
            hasCurrentCollectionFailure
        hasCurrentCollectionFailure =
            projectCurrentSourceJob(
                sourceJobStatus = facts.aValueSourceJobStatus,
                issueCodes = issueCodes,
            ) ||
            hasCurrentCollectionFailure
        hasCurrentCollectionFailure =
            projectCurrentFeature(facts.bidResultState, issueCodes) ||
            hasCurrentCollectionFailure

        val issues = issueCodes.map(::issueFor)
        val status =
            when {
                hasCurrentCollectionFailure -> AdminBidNoticeDataQualityStatus.COLLECTION_FAILED
                issues.any { it.severity == AdminBidNoticeQualitySeverity.WARNING } ->
                    AdminBidNoticeDataQualityStatus.ACTION_REQUIRED
                issues.isNotEmpty() -> AdminBidNoticeDataQualityStatus.INCOMPLETE
                else -> AdminBidNoticeDataQualityStatus.HEALTHY
            }
        return AdminBidNoticeQualityProjection(status, issues)
    }

    private fun projectCurrentFeature(
        state: AdminBidNoticeCurrentFeatureState?,
        issueCodes: MutableSet<AdminBidNoticeQualityIssueCode>,
    ): Boolean {
        if (state == null) return false
        var hasFailure = projectCurrentSourceJob(state.lastSourceJobStatus, issueCodes)
        if (state.hasCurrentFailure) {
            issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_FAILED
            hasFailure = true
        }
        return hasFailure
    }

    private fun projectCurrentSourceJob(
        sourceJobStatus: NaraSourcePayloadJobStatus?,
        issueCodes: MutableSet<AdminBidNoticeQualityIssueCode>,
    ): Boolean =
        when (sourceJobStatus) {
            NaraSourcePayloadJobStatus.FAILED -> {
                issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_FAILED
                true
            }
            NaraSourcePayloadJobStatus.PARTIALLY_PROCESSED -> {
                issueCodes += AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED
                false
            }
            else -> false
        }

    private fun NaraCollectionRunOperation.pendingIssueCode(): AdminBidNoticeQualityIssueCode =
        when (this) {
            NaraCollectionRunOperation.LICENSE_LIMIT -> AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_PENDING
            NaraCollectionRunOperation.PARTICIPATION_REGION ->
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_PENDING
            else -> AdminBidNoticeQualityIssueCode.COLLECTION_RUN_ATTENTION_REQUIRED
        }

    private fun issueFor(code: AdminBidNoticeQualityIssueCode): AdminBidNoticeQualityIssue {
        val (label, description, severity) = ISSUE_DEFINITIONS.getValue(code)
        return AdminBidNoticeQualityIssue(code, label, description, severity)
    }

    companion object {
        private val CURRENT_RUN_OPERATIONS =
            setOf(
                NaraCollectionRunOperation.BID_NOTICE_LIST,
                NaraCollectionRunOperation.LICENSE_LIMIT,
                NaraCollectionRunOperation.PARTICIPATION_REGION,
            )

        private val ISSUE_DEFINITIONS =
            mapOf(
                AdminBidNoticeQualityIssueCode.SOURCE_JOB_FAILED to
                    Triple("원천 처리 실패", "현재 수집 작업이 최종 실패했습니다.", AdminBidNoticeQualitySeverity.ERROR),
                AdminBidNoticeQualityIssueCode.SOURCE_JOB_PARTIALLY_PROCESSED to
                    Triple("일부 처리 실패", "현재 수집 작업의 일부 항목을 처리하지 못했습니다.", AdminBidNoticeQualitySeverity.WARNING),
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_FETCH_FAILED to
                    Triple("참가가능지역 수집 실패", "참가가능지역 수집이 실패했습니다.", AdminBidNoticeQualitySeverity.ERROR),
                AdminBidNoticeQualityIssueCode.PARTICIPATION_REGION_PENDING to
                    Triple("참가가능지역 확인 중", "참가가능지역 수집이 완료되지 않았습니다.", AdminBidNoticeQualitySeverity.INFO),
                AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_FETCH_FAILED to
                    Triple("면허제한 수집 실패", "면허제한 수집이 실패했습니다.", AdminBidNoticeQualitySeverity.ERROR),
                AdminBidNoticeQualityIssueCode.LICENSE_LIMIT_PENDING to
                    Triple("면허제한 확인 중", "면허제한 수집이 완료되지 않았습니다.", AdminBidNoticeQualitySeverity.INFO),
                AdminBidNoticeQualityIssueCode.REGION_MAPPING_REVIEW_REQUIRED to
                    Triple("지역 매핑 확인 필요", "참가가능지역 매핑을 확인해야 합니다.", AdminBidNoticeQualitySeverity.WARNING),
                AdminBidNoticeQualityIssueCode.A_VALUE_RECONCILIATION_REQUIRED to
                    Triple("A값 확인 필요", "공고와 기초금액 응답의 A값을 확인해야 합니다.", AdminBidNoticeQualitySeverity.WARNING),
                AdminBidNoticeQualityIssueCode.NOTICE_PUBLISHED_AT_MISSING to
                    Triple("공고일 누락", "공고 게시일시가 없습니다.", AdminBidNoticeQualitySeverity.INFO),
                AdminBidNoticeQualityIssueCode.CONTRACT_METHOD_MISSING to
                    Triple("계약방법 누락", "계약방법이 없습니다.", AdminBidNoticeQualitySeverity.INFO),
                AdminBidNoticeQualityIssueCode.COLLECTION_RUN_ATTENTION_REQUIRED to
                    Triple("수집 상태 확인 필요", "현재 수집 또는 보강 상태가 아직 확정되지 않았습니다.", AdminBidNoticeQualitySeverity.INFO),
            )
    }
}
