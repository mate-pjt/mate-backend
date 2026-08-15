package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileChangeProposalDecisionServiceTest {
    @Test
    fun `다른 회사 ADMIN은 proposal 결정 transaction 전에 기존 membership 403이다`() {
        val transactionService = mock(CompanyProfileProposalDecisionTransactionService::class.java)
        val queryPort = mock(CompanyProfileProposalQueryPort::class.java)
        val service =
            CompanyProfileChangeProposalDecisionService(
                membership(companyId = COMPANY_ID + 1),
                transactionService,
                queryPort,
                CompanyProfileProposalResultMapper(),
            )

        val error = assertThrows<MateException> { service.decide(command()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        verifyNoInteractions(transactionService, queryPort)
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

    private fun membership(companyId: Long): CompanyMembershipQueryUseCase =
        object : CompanyMembershipQueryUseCase {
            override fun findActive(accountId: Long): CompanyMembershipResult = result(companyId)

            override fun requireRole(
                accountId: Long,
                requiredRole: CompanyRole,
            ): CompanyMembershipResult = result(companyId)
        }

    private fun result(companyId: Long) =
        CompanyMembershipResult(
            id = 1L,
            accountId = ACCOUNT_ID,
            companyId = companyId,
            role = CompanyRole.ADMIN,
            jobTitle = null,
            department = null,
            status = CompanyMembershipStatus.ACTIVE,
            joinedAt = NOW,
            endedAt = null,
            endedByAccountId = null,
            createdAt = NOW,
            updatedAt = NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 11L
        const val COMPANY_ID = 22L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
