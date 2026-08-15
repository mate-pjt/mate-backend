package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipQueryUseCase
import kr.co.mate.mate_api.application.port.input.companymembership.CompanyMembershipResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipStatus
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

class CompanyPublicProcurementPerformanceQueryServiceCoverageTest {
    @Test
    fun `explicit inclusive range와 bounded limit으로 저장 관측을 response에 매핑한다`() {
        var captured: CompanyPublicProcurementPerformanceReadQuery? = null
        val readModel =
            CompanyPublicProcurementPerformanceReadModel(
                basisYear = 2025,
                periodType = PublicProcurementPerformancePeriodType.COMPLETED_YEAR,
                periodStart = LocalDate.of(2025, 1, 1),
                periodEnd = LocalDate.of(2025, 12, 31),
                constructionContractCount = BigDecimal("9007199254740993"),
                constructionContractAmountKrw = BigDecimal("123456789012345678901234567890"),
                linkSystemName = "공공조달",
                observedAt = NOW,
            )
        val readPort =
            CompanyPublicProcurementPerformanceReadPort {
                captured = it
                listOf(readModel)
            }

        val result = service(readPort).get(command(fromYear = 2024, toYear = 2025))

        assertThat(captured)
            .isEqualTo(CompanyPublicProcurementPerformanceReadQuery(COMPANY_ID, 2026, 2024, 2025, 11))
        assertThat(result.fromYear).isEqualTo(2024)
        assertThat(result.toYear).isEqualTo(2025)
        assertThat(result.items.single().constructionContractAmountKrw)
            .isEqualByComparingTo("123456789012345678901234567890")
        assertThat(result.items.single().toString()).doesNotContain("공공조달", "123456789012345678901234567890")
    }

    @Test
    fun `invalid range는 read port 호출 전에 query error다`() {
        var readCalls = 0
        val readPort =
            CompanyPublicProcurementPerformanceReadPort {
                readCalls += 1
                emptyList()
            }

        val error = assertThrows<MateException> { service(readPort).get(command(fromYear = 2027, toYear = 2026)) }

        assertThat(error.errorCode).isEqualTo(CompanyProfileQueryErrorCode.INVALID_PERFORMANCE_YEAR_RANGE)
        assertThat(readCalls).isZero()
    }

    private fun service(readPort: CompanyPublicProcurementPerformanceReadPort) =
        CompanyPublicProcurementPerformanceQueryService(membershipQuery(), readPort, CLOCK)

    private fun command(
        fromYear: Int?,
        toYear: Int?,
    ) = GetCompanyPublicProcurementPerformancesCommand(ACCOUNT_ID, COMPANY_ID, fromYear, toYear)

    private fun membershipQuery() =
        object : CompanyMembershipQueryUseCase {
            override fun findActive(accountId: Long): CompanyMembershipResult = membership()

            override fun requireRole(
                accountId: Long,
                requiredRole: CompanyRole,
            ): CompanyMembershipResult = membership()
        }

    private fun membership() =
        CompanyMembershipResult(
            id = 1,
            accountId = ACCOUNT_ID,
            companyId = COMPANY_ID,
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
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-15T12:00:00+09:00")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-15T03:00:00Z"), ZoneOffset.UTC)
    }
}
