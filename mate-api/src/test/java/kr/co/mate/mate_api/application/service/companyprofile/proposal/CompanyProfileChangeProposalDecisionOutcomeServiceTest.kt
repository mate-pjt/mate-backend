package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalConflictReason
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalDecisionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyProfileProposalDecision
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileChangeProposalDecisionOutcomeServiceTest {
    private val transactionService = mock(CompanyProfileProposalDecisionTransactionService::class.java)
    private val queryPort = mock(CompanyProfileProposalQueryPort::class.java)
    private val proposalId = UUID.randomUUID()
    private val itemId = UUID.randomUUID()

    @Test
    fun `결정 완료는 transaction 뒤 최신 proposal을 typed completed로 반환한다`() {
        val command = command()
        `when`(transactionService.decide(ACCOUNT_ID, COMPANY_ID, proposalId, command.items))
            .thenReturn(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        `when`(queryPort.findOne(COMPANY_ID, proposalId)).thenReturn(latest())

        val outcome = service().decide(command)

        assertThat(outcome).isInstanceOf(CompanyProfileProposalDecisionOutcome.Completed::class.java)
        assertThat(outcome.latest.proposalId).isEqualTo(proposalId)
    }

    @Test
    fun `typed conflict도 write 결과 뒤 최신 proposal과 함께 반환한다`() {
        val command = command()
        `when`(transactionService.decide(ACCOUNT_ID, COMPANY_ID, proposalId, command.items))
            .thenReturn(
                CompanyProfileProposalDecisionTransactionOutcome.Conflict(
                    CompanyProfileProposalConflictReason.TARGET_STALE,
                ),
            )
        `when`(queryPort.findOne(COMPANY_ID, proposalId)).thenReturn(latest())

        val outcome = service().decide(command) as CompanyProfileProposalDecisionOutcome.Conflict

        assertThat(outcome.reason).isEqualTo(CompanyProfileProposalConflictReason.TARGET_STALE)
        assertThat(outcome.latest.proposalId).isEqualTo(proposalId)
    }

    @Test
    fun `결정 직후 proposal이 company scope에서 사라지면 404로 축약한다`() {
        val command = command()
        `when`(transactionService.decide(ACCOUNT_ID, COMPANY_ID, proposalId, command.items))
            .thenReturn(CompanyProfileProposalDecisionTransactionOutcome.Completed)
        `when`(queryPort.findOne(COMPANY_ID, proposalId)).thenReturn(null)

        val error = assertThrows<MateException> { service().decide(command) }

        assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.NOT_FOUND)
    }

    @Test
    fun `transaction의 batch validation 오류는 최신 proposal 조회 없이 전파된다`() {
        val invalidCommands =
            listOf(
                command(emptyList()),
                command(listOf(item(), item())),
                command(listOf(item(expectedVersion = 0L))),
            )

        invalidCommands.forEach { invalid ->
            `when`(transactionService.decide(ACCOUNT_ID, COMPANY_ID, proposalId, invalid.items))
                .thenThrow(MateException(CompanyProfileProposalErrorCode.INVALID_DECISION))
            val error = assertThrows<MateException> { service().decide(invalid) }
            assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.INVALID_DECISION)
        }
        verifyNoInteractions(queryPort)
    }

    private fun service() =
        CompanyProfileChangeProposalDecisionService(
            transactionService,
            queryPort,
            CompanyProfileProposalResultMapper(),
        )

    private fun command(items: List<CompanyProfileProposalItemDecisionCommand> = listOf(item())) =
        DecideCompanyProfileChangeProposalCommand(ACCOUNT_ID, COMPANY_ID, proposalId, items)

    private fun item(expectedVersion: Long = 1L) =
        CompanyProfileProposalItemDecisionCommand(itemId, CompanyProfileProposalDecision.ACCEPT, expectedVersion)

    private fun latest() =
        CompanyProfileProposalReadModel(
            proposalId,
            CompanyProfileProposalStatus.DECIDED,
            2L,
            "G2B_REPORT",
            UUID.randomUUID(),
            null,
            null,
            NOW,
            emptyList(),
        )

    private companion object {
        const val ACCOUNT_ID = 81L
        const val COMPANY_ID = 82L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
