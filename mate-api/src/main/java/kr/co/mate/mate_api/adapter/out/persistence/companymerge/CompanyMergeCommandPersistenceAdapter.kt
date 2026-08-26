package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.ApproveCompanyMergeRepresentativesPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeCommandPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeManualSettingsPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.DecideCompanyMergeMembersPersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.FinalizeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RejectCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RequestCompanyMergePersistenceCommand
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** 같은 Spring transaction 안에서 검토 저장과 최종 이전 writer를 조합한다. */
@Repository
class CompanyMergeCommandPersistenceAdapter(
    private val reviewWriter: CompanyMergeReviewWriter,
    private val finalizeWriter: CompanyMergeFinalizeWriter,
) : CompanyMergeCommandPersistencePort {
    @Transactional
    override fun request(command: RequestCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome = reviewWriter.request(command)

    @Transactional
    override fun decideMembers(command: DecideCompanyMergeMembersPersistenceCommand): CompanyMergePersistenceOutcome =
        reviewWriter.decideMembers(command)

    @Transactional
    override fun decideManualSettings(command: DecideCompanyMergeManualSettingsPersistenceCommand): CompanyMergePersistenceOutcome =
        reviewWriter.decideManualSettings(command)

    @Transactional
    override fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesPersistenceCommand): CompanyMergePersistenceOutcome =
        reviewWriter.approveRepresentatives(command)

    @Transactional
    override fun reject(command: RejectCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome = reviewWriter.reject(command)

    @Transactional
    override fun finalize(command: FinalizeCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome =
        finalizeWriter.finalize(command)
}
