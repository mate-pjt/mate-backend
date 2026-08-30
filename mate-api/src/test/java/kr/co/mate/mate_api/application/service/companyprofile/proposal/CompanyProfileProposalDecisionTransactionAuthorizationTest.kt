package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationContext
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCapabilityProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyCertificationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryMembershipProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyIndustryRepresentativeProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileBasicInformationProposalDecisionPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalAggregatePersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalDecisionPersistencePort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class CompanyProfileProposalDecisionTransactionAuthorizationTest {
    private val authorization = mock(CompanyAuthorizationUseCase::class.java)
    private val state = mock(CompanyProfileProposalDecisionPersistencePort::class.java)
    private val aggregate = mock(CompanyProfileProposalAggregatePersistencePort::class.java)
    private val capability = mock(CompanyCapabilityProposalDecisionPort::class.java)
    private val certification = mock(CompanyCertificationProposalDecisionPort::class.java)
    private val membership = mock(CompanyIndustryMembershipProposalDecisionPort::class.java)
    private val representative = mock(CompanyIndustryRepresentativeProposalDecisionPort::class.java)
    private val basicInformation = mock(CompanyProfileBasicInformationProposalDecisionPort::class.java)
    private val service =
        CompanyProfileProposalDecisionTransactionService(
            authorization,
            state,
            aggregate,
            capability,
            certification,
            membership,
            representative,
            basicInformation,
            Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
        )

    @Test
    fun `company lock 실패는 authorization과 proposal 접근 전에 404다`() {
        `when`(state.lockCompany(COMPANY_ID)).thenReturn(false)

        val error = assertThrows<MateException> { service.decide(ACCOUNT_ID, COMPANY_ID, UUID.randomUUID(), emptyList()) }

        assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.NOT_FOUND)
        verify(state).lockCompany(COMPANY_ID)
        verifyNoInteractions(authorization, aggregate, capability, certification, membership, representative, basicInformation)
        verifyNoMoreInteractions(state)
    }

    @Test
    fun `company lock 직후 최신 review leaf가 거부되면 proposal write를 시작하지 않는다`() {
        `when`(state.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(
            authorization.requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW,
            ),
        ).thenThrow(MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN))

        val error = assertThrows<MateException> { service.decide(ACCOUNT_ID, COMPANY_ID, UUID.randomUUID(), emptyList()) }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        inOrder(state, authorization).apply {
            verify(state).lockCompany(COMPANY_ID)
            verify(authorization).requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW,
            )
        }
        verifyNoInteractions(aggregate, capability, certification, membership, representative, basicInformation)
        verifyNoMoreInteractions(state)
    }

    @Test
    fun `batch validation은 company lock과 current authorization 뒤 proposal 접근 전에 수행된다`() {
        `when`(state.lockCompany(COMPANY_ID)).thenReturn(true)
        `when`(
            authorization.requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW,
            ),
        ).thenReturn(CompanyAuthorizationContext(1L, ACCOUNT_ID, COMPANY_ID))

        val error = assertThrows<MateException> { service.decide(ACCOUNT_ID, COMPANY_ID, UUID.randomUUID(), emptyList()) }

        assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.INVALID_DECISION)
        inOrder(state, authorization).apply {
            verify(state).lockCompany(COMPANY_ID)
            verify(authorization).requirePermission(
                ACCOUNT_ID,
                COMPANY_ID,
                CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW,
            )
        }
        verifyNoMoreInteractions(state)
        verifyNoInteractions(aggregate, capability, certification, membership, representative, basicInformation)
    }

    private companion object {
        const val ACCOUNT_ID = 11L
        const val COMPANY_ID = 22L
    }
}
