package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformanceResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyPublicProcurementPerformancesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.query.PublicProcurementPerformanceQueryPolicy
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** 공사실적 ADMIN 권한·서울 현재연도·bounded range를 조정하는 조회 service다. */
@Service
class CompanyPublicProcurementPerformanceQueryService(
    private val membershipQuery: CompanyMembershipQueryUseCase,
    private val readPort: CompanyPublicProcurementPerformanceReadPort,
    private val clock: Clock,
) : GetCompanyPublicProcurementPerformancesUseCase {
    /** 저장 SUCCESS 관측만 읽고 외부 수집은 시작하지 않는다. */
    @Transactional(readOnly = true)
    override fun get(command: GetCompanyPublicProcurementPerformancesCommand): CompanyPublicProcurementPerformancesResult {
        requireCompanyAdmin(command.accountId, command.companyId)
        val currentYear = LocalDate.ofInstant(clock.instant(), SEOUL).year
        val range =
            PublicProcurementPerformanceQueryPolicy.resolve(command.fromYear, command.toYear, currentYear)
                ?: throw MateException(CompanyProfileQueryErrorCode.INVALID_PERFORMANCE_YEAR_RANGE)
        val values =
            readPort.findLatestByYear(
                CompanyPublicProcurementPerformanceReadQuery(
                    companyId = command.companyId,
                    currentYear = currentYear,
                    fromYear = range.fromYear,
                    toYear = range.toYear,
                    limit = PublicProcurementPerformanceQueryPolicy.MAX_YEAR_COUNT + 1,
                ),
            )
        if (values.size > PublicProcurementPerformanceQueryPolicy.MAX_YEAR_COUNT) {
            throw MateException(CompanyProfileQueryErrorCode.RESULT_LIMIT_EXCEEDED)
        }
        return CompanyPublicProcurementPerformancesResult(
            fromYear = range.fromYear,
            toYear = range.toYear,
            items =
                values.map {
                    CompanyPublicProcurementPerformanceResult(
                        it.basisYear,
                        it.periodType,
                        it.periodStart,
                        it.periodEnd,
                        it.constructionContractCount,
                        it.constructionContractAmountKrw,
                        it.linkSystemName,
                        it.observedAt,
                    )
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

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
