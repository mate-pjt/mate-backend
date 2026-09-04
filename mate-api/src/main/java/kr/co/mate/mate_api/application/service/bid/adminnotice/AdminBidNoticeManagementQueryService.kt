package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.list.AdminBidNoticeExclusionStatus
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.management.AdminBidNoticeManagementResult
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeEnrichmentStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AdminBidNoticeManagementQueryService(
    private val factsPort: AdminBidNoticeFactsPort,
    private val qualityProjector: AdminBidNoticeQualityProjector,
    private val actionPolicy: AdminBidNoticeActionPolicy,
    private val revisionPolicy: AdminBidNoticeRevisionPolicy,
) : AdminBidNoticeManagementQueryUseCase {
    override fun getManagementSummary(query: AdminBidNoticeManagementQuery): AdminBidNoticeManagementResult {
        validateId(query.bidNoticeId)
        val facts = factsPort.findByBidNoticeId(query.bidNoticeId) ?: notFound(query.bidNoticeId)
        val quality = qualityProjector.project(facts)
        return AdminBidNoticeManagementResult(
            bidNoticeId = facts.bidNoticeId,
            licenseLimitStatus = facts.licenseLimitStatus ?: BidNoticeEnrichmentStatus.UNKNOWN,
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
            userPublished = facts.userPublished,
        )
    }
}

internal fun validateId(bidNoticeId: Long) {
    if (bidNoticeId <= 0) throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE, "bidNoticeId는 양수여야 합니다.")
}

internal fun notFound(bidNoticeId: Long): Nothing =
    throw MateException(GlobalErrorCode.RESOURCE_NOT_FOUND, "입찰공고를 찾을 수 없습니다. id=$bidNoticeId")
