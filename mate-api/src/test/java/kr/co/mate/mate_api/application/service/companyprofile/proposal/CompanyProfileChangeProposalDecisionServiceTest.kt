package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.util.UUID

class CompanyProfileChangeProposalDecisionServiceTest {
    @Test
    fun `다른 회사 ADMIN은 proposal 결정 transaction 전에 기존 membership 403이다`() {
        val transactionService = mock(CompanyProfileProposalDecisionTransactionService::class.java)
        val queryPort = mock(CompanyProfileProposalQueryPort::class.java)
        val service =
            CompanyProfileChangeProposalDecisionService(
                transactionService,
                queryPort,
                CompanyProfileProposalResultMapper(),
            )

        val request = command()
        `when`(transactionService.decide(request.accountId, request.companyId, request.proposalId, request.items))
            .thenThrow(MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN))
        val error = assertThrows<MateException> { service.decide(request) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        verifyNoInteractions(queryPort)
    }

    private fun command() =
        DecideCompanyProfileChangeProposalCommand(
            accountId = ACCOUNT_ID,
            companyId = COMPANY_ID,
            proposalId = UUID.randomUUID(),
            items =
                listOf(
                    CompanyProfileProposalItemDecisionCommand(
                        UUID.randomUUID(),
                        CompanyProfileProposalDecision.REJECT,
                        1L,
                    ),
                ),
        )

    private companion object {
        const val ACCOUNT_ID = 11L
        const val COMPANY_ID = 22L
    }
}
