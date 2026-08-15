package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadPage
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.OffsetDateTime
import java.util.UUID

class CompanyProfileChangeProposalQueryServiceTest {
    @Test
    fun `status 미지정은 actionable 두 상태와 checked offset을 사용한다`() {
        val port = RecordingPort()
        val service = CompanyProfileChangeProposalQueryService(membership(), port, CompanyProfileProposalResultMapper())

        service.get(GetCompanyProfileChangeProposalsCommand(ACCOUNT_ID, COMPANY_ID, null, 3, 2))

        assertThat(port.query?.statuses).containsExactlyInAnyOrder(
            CompanyProfileProposalStatus.PENDING,
            CompanyProfileProposalStatus.PARTIALLY_DECIDED,
        )
        assertThat(port.query?.offset).isEqualTo(6)
    }

    @Test
    fun `명시 status는 exact 한 상태만 조회한다`() {
        val port = RecordingPort()
        val service = CompanyProfileChangeProposalQueryService(membership(), port, CompanyProfileProposalResultMapper())

        service.get(GetCompanyProfileChangeProposalsCommand(ACCOUNT_ID, COMPANY_ID, CompanyProfileProposalStatus.DECIDED, 0, 1))

        assertThat(port.query?.statuses).containsExactly(CompanyProfileProposalStatus.DECIDED)
    }

    @Test
    fun `page size 곱셈 overflow는 port 호출 전 400이다`() {
        val port = RecordingPort()
        val service = CompanyProfileChangeProposalQueryService(membership(), port, CompanyProfileProposalResultMapper())

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyProfileChangeProposalsCommand(ACCOUNT_ID, COMPANY_ID, null, Int.MAX_VALUE, 2))
            }

        assertThat(error.errorCode).isEqualTo(CompanyProfileProposalErrorCode.INVALID_QUERY)
        assertThat(port.query).isNull()
    }

    @Test
    fun `다른 회사 ADMIN은 proposal 조회 전에 기존 membership 403이다`() {
        val port = RecordingPort()
        val service = CompanyProfileChangeProposalQueryService(membership(COMPANY_ID + 1), port, CompanyProfileProposalResultMapper())

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyProfileChangeProposalsCommand(ACCOUNT_ID, COMPANY_ID, null, 0, 2))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(port.query).isNull()
    }

    private class RecordingPort : CompanyProfileProposalQueryPort {
        var query: CompanyProfileProposalReadQuery? = null

        override fun findPage(query: CompanyProfileProposalReadQuery): CompanyProfileProposalReadPage {
            this.query = query
            return CompanyProfileProposalReadPage(emptyList(), 0L)
        }

        override fun findOne(
            companyId: Long,
            proposalId: UUID,
        ): CompanyProfileProposalReadModel? = null
    }

    private fun membership(companyId: Long = COMPANY_ID): CompanyMembershipQueryUseCase =
        object : CompanyMembershipQueryUseCase {
            override fun findActive(accountId: Long): CompanyMembershipResult = result(companyId)

            override fun requireRole(
                accountId: Long,
                requiredRole: CompanyRole,
            ): CompanyMembershipResult = result(companyId)
        }

    private fun result(companyId: Long) =
        CompanyMembershipResult(
            1L,
            ACCOUNT_ID,
            companyId,
            CompanyRole.ADMIN,
            null,
            null,
            CompanyMembershipStatus.ACTIVE,
            NOW,
            null,
            null,
            NOW,
            NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 1L
        const val COMPANY_ID = 2L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T00:00:00Z")
    }
}
