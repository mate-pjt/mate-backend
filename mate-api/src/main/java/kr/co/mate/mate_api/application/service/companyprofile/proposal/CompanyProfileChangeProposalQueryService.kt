package kr.co.mate.mate_api.application.service.companyprofile.proposal

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileChangeProposalPageResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalQueryPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileProposalReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

/** ADMIN 권한과 actionable/exact status 및 page bound를 적용하는 proposal 조회 service다. */
@Service
class CompanyProfileChangeProposalQueryService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val queryPort: CompanyProfileProposalQueryPort,
    private val resultMapper: CompanyProfileProposalResultMapper,
) : GetCompanyProfileChangeProposalsUseCase {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun get(command: GetCompanyProfileChangeProposalsCommand): CompanyProfileChangeProposalPageResult {
        requireCompanyAdmin(command.accountId, command.companyId)
        if (command.page < 0 || command.size !in 1..MAX_PAGE_SIZE) invalidQuery()
        val offset = runCatching { Math.multiplyExact(command.page, command.size) }.getOrElse { invalidQuery() }
        val page =
            queryPort.findPage(
                CompanyProfileProposalReadQuery(
                    companyId = command.companyId,
                    statuses = command.status?.let(::setOf) ?: ACTIONABLE_STATUSES,
                    offset = offset,
                    size = command.size,
                ),
            )
        return CompanyProfileChangeProposalPageResult(
            items = page.items.map(resultMapper::toResult),
            page = command.page,
            size = command.size,
            totalElements = page.totalElements,
            totalPages =
                if (page.totalElements == 0L) {
                    0
                } else {
                    ((page.totalElements - 1L) / command.size + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                },
        )
    }

    private fun requireCompanyAdmin(
        accountId: Long,
        companyId: Long,
    ) {
        val membership = membershipQuery.requireRole(accountId, CompanyRole.ADMIN)
        if (membership.companyId != companyId) throw MateException(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
    }

    private fun invalidQuery(): Nothing = throw MateException(CompanyProfileProposalErrorCode.INVALID_QUERY)

    private companion object {
        const val MAX_PAGE_SIZE = 2
        val ACTIONABLE_STATUSES =
            setOf(
                CompanyProfileProposalStatus.PENDING,
                CompanyProfileProposalStatus.PARTIALLY_DECIDED,
            )
    }
}
