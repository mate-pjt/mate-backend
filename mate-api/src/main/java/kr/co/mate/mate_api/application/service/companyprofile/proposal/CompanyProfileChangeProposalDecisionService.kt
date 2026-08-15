package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalDecisionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service

/** ADMIN 권한·request bound를 확인하고 transaction 결과에 최신 typed proposal을 결합한다. */
@Service
class CompanyProfileChangeProposalDecisionService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val transactionService: CompanyProfileProposalDecisionTransactionService,
    private val queryPort: CompanyProfileProposalQueryPort,
    private val resultMapper: CompanyProfileProposalResultMapper,
) : DecideCompanyProfileChangeProposalUseCase {
    override fun decide(command: DecideCompanyProfileChangeProposalCommand): CompanyProfileProposalDecisionOutcome {
        requireCompanyAdmin(command.accountId, command.companyId)
        if (command.items.isEmpty() || command.items.size > MAX_BATCH_ITEMS) invalidDecision()
        if (command.items.distinctBy { it.itemId }.size != command.items.size) invalidDecision()
        if (command.items.any { it.expectedVersion <= 0L }) invalidDecision()
        val transactionOutcome =
            transactionService.decide(
                command.accountId,
                command.companyId,
                command.proposalId,
                command.items,
            )
        val latest =
            queryPort
                .findOne(command.companyId, command.proposalId)
                ?.let(resultMapper::toResult)
                ?: throw MateException(CompanyProfileProposalErrorCode.NOT_FOUND)
        return when (transactionOutcome) {
            CompanyProfileProposalDecisionTransactionOutcome.Completed -> CompanyProfileProposalDecisionOutcome.Completed(latest)
            is CompanyProfileProposalDecisionTransactionOutcome.Conflict ->
                CompanyProfileProposalDecisionOutcome.Conflict(transactionOutcome.reason, latest)
        }
    }

    private fun requireCompanyAdmin(
        accountId: Long,
        companyId: Long,
    ) {
        val membership = membershipQuery.requireRole(accountId, CompanyRole.ADMIN)
        if (membership.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }

    private fun invalidDecision(): Nothing = throw MateException(CompanyProfileProposalErrorCode.INVALID_DECISION)

    private companion object {
        const val MAX_BATCH_ITEMS = 100
    }
}
