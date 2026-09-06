package kr.co.mate.mate_api.adapter.out.persistence.companymerge

import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergePersistenceOutcome
import kr.co.mate.mate_api.application.port.out.companymerge.CompanyMergeProposalPersistencePort
import kr.co.mate.mate_api.application.port.out.companymerge.ProposeCompanyMergePersistenceCommand
import kr.co.mate.mate_api.application.port.out.companymerge.RespondToCompanyMergeProposalPersistenceCommand
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/** 제안과 응답 writer가 기록하는 case·알림을 같은 Spring transaction으로 묶는다. */
@Repository
class CompanyMergeProposalPersistenceAdapter(
    private val dsl: DSLContext,
    private val writer: CompanyMergeProposalWriter,
) : CompanyMergeProposalPersistencePort {
    @Transactional
    override fun propose(command: ProposeCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome = writer.propose(dsl, command)

    @Transactional
    override fun respond(command: RespondToCompanyMergeProposalPersistenceCommand): CompanyMergePersistenceOutcome =
        writer.respond(dsl, command)
}
