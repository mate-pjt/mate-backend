package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadPage
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID

class CompanyProfileChangeProposalQueryServiceTest {
    @Test
    fun `status 미지정은 actionable 두 상태와 checked offset을 사용한다`() {
        val port = RecordingPort()
        val authorization = membership()
        val service = CompanyProfileChangeProposalQueryService(authorization, port, CompanyProfileProposalResultMapper())

        service.get(GetCompanyProfileChangeProposalsCommand(ACCOUNT_ID, COMPANY_ID, null, 3, 2))

        assertThat(port.query?.statuses).containsExactlyInAnyOrder(
            CompanyProfileProposalStatus.PENDING,
            CompanyProfileProposalStatus.PARTIALLY_DECIDED,
        )
        assertThat(port.query?.offset).isEqualTo(6)
        assertThat(authorization.calls.single().permission)
            .isEqualTo(CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW)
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

    private fun membership(companyId: Long = COMPANY_ID): RecordingCompanyAuthorization = RecordingCompanyAuthorization(companyId)

    private companion object {
        const val ACCOUNT_ID = 1L
        const val COMPANY_ID = 2L
    }
}
