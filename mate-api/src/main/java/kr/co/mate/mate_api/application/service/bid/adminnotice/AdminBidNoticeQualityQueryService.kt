package kr.co.mate.mate_api.application.service.bid.adminnotice

import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQuery
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityQueryUseCase
import kr.co.mate.mate_api.application.port.input.bid.adminnotice.quality.AdminBidNoticeQualityResult
import kr.co.mate.mate_api.application.port.out.bid.adminnotice.AdminBidNoticeFactsPort
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class AdminBidNoticeQualityQueryService(
    private val factsPort: AdminBidNoticeFactsPort,
    private val qualityProjector: AdminBidNoticeQualityProjector,
    private val revisionPolicy: AdminBidNoticeRevisionPolicy,
) : AdminBidNoticeQualityQueryUseCase {
    override fun getQualityIssues(query: AdminBidNoticeQualityQuery): AdminBidNoticeQualityResult {
        validateId(query.bidNoticeId)
        val facts = factsPort.findByBidNoticeId(query.bidNoticeId) ?: notFound(query.bidNoticeId)
        val quality = qualityProjector.project(facts)
        return AdminBidNoticeQualityResult(
            bidNoticeId = facts.bidNoticeId,
            status = quality.status,
            issueCount = quality.issues.size,
            issues = quality.issues,
            revision = revisionPolicy.create(facts.bidNoticeId, facts.updatedAt),
        )
    }
}
