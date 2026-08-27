package kr.co.mate.mate_api.adapter.out.persistence.companyregistrationdispute

import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailQueryPort
import kr.co.mate.mate_api.application.port.out.companyregistrationdispute.CompanyRegistrationDisputeDetailReadModel
import org.springframework.stereotype.Repository

/** 사건 존재를 확인한 뒤 같은 사건 번호로 조회한 상세 항목만 묶어 반환한다. */
@Repository
internal class CompanyRegistrationDisputeDetailPersistenceAdapter(
    private val overviewReader: CompanyRegistrationDisputeCaseOverviewReader,
    private val verificationReader: CompanyRegistrationDisputeVerificationEvidenceReader,
    private val contactReader: CompanyRegistrationDisputeContactHistoryReader,
    private val cleanupReader: CompanyRegistrationDisputeCleanupStatusReader,
    private val decisionReader: CompanyRegistrationDisputeDecisionHistoryReader,
) : CompanyRegistrationDisputeDetailQueryPort {
    override fun findDetail(
        caseId: Long,
        contactLimit: Int,
        decisionLimit: Int,
    ): CompanyRegistrationDisputeDetailReadModel? {
        val overview = overviewReader.find(caseId) ?: return null
        return CompanyRegistrationDisputeDetailReadModel(
            overview,
            verificationReader.find(overview),
            contactReader.find(overview.caseId, overview.sourceCompany.id, contactLimit),
            cleanupReader.find(overview.caseId, overview.sourceCompany.id),
            decisionReader.find(overview.caseId, decisionLimit),
        )
    }
}
