package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileDataStatusesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileDataStatusReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.support.companymembership.RecordingCompanyAuthorization
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class CompanyProfileDataStatusQueryServiceTest {
    @Test
    fun `묶음마다 자기 단계와 제안 종류와 저장값 연도로 상태를 정한다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID)
        val performanceQueries = mutableListOf<CompanyPublicProcurementPerformanceReadQuery>()
        val service =
            service(
                authorization = authorization,
                steps =
                    mapOf(
                        CompanyProfileEnrichmentStepType.G2B_CAPABILITY_REPORT to CompanyProfileEnrichmentStepStatus.SUCCESS,
                        CompanyProfileEnrichmentStepType.PUBLIC_PROCUREMENT_CONSTRUCTION_PERFORMANCE to
                            CompanyProfileEnrichmentStepStatus.PERMANENT_FAILURE,
                    ),
                pending = setOf(CompanyProfileProposalFieldType.PUBLIC_CERTIFICATION),
                capabilityDates = listOf(LocalDate.of(2026, 3, 1)),
                performanceQueries = performanceQueries,
            )

        val result = service.get(GetCompanyProfileDataStatusesCommand(ACCOUNT_ID, COMPANY_ID))

        assertThat(result).isEqualTo(
            CompanyProfileDataStatusesResult(
                constructionCapability = CompanyProfileDataStatus.NONE,
                publicCertification = CompanyProfileDataStatus.NEW_DATA_PENDING,
                publicProcurementPerformance = CompanyProfileDataStatus.FETCH_FAILED,
            ),
        )
        assertThat(performanceQueries.single()).isEqualTo(CompanyPublicProcurementPerformanceReadQuery(COMPANY_ID, 2026, 2026, 2026, 1))
        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_VIEW)
    }

    @Test
    fun `저장값이 지난해 것뿐이면 올해 자료 없음이다`() {
        val result =
            service(capabilityDates = listOf(LocalDate.of(2025, 12, 31)))
                .get(GetCompanyProfileDataStatusesCommand(ACCOUNT_ID, COMPANY_ID))

        assertThat(result.constructionCapability).isEqualTo(CompanyProfileDataStatus.NO_DATA_THIS_YEAR)
        assertThat(result.publicCertification).isEqualTo(CompanyProfileDataStatus.NONE)
        assertThat(result.publicProcurementPerformance).isEqualTo(CompanyProfileDataStatus.NO_DATA_THIS_YEAR)
    }

    @Test
    fun `회사 정보 조회 권한이 없으면 저장값을 읽기 전에 실패한다`() {
        val authorization = RecordingCompanyAuthorization(COMPANY_ID, denied = true)

        assertThrows<MateException> {
            service(authorization = authorization).get(GetCompanyProfileDataStatusesCommand(ACCOUNT_ID, COMPANY_ID))
        }
    }

    private fun service(
        authorization: RecordingCompanyAuthorization = RecordingCompanyAuthorization(COMPANY_ID),
        steps: Map<CompanyProfileEnrichmentStepType, CompanyProfileEnrichmentStepStatus> = emptyMap(),
        pending: Set<CompanyProfileProposalFieldType> = emptySet(),
        capabilityDates: List<LocalDate> = emptyList(),
        performanceQueries: MutableList<CompanyPublicProcurementPerformanceReadQuery> = mutableListOf(),
    ): CompanyProfileDataStatusQueryService =
        CompanyProfileDataStatusQueryService(
            authorization = authorization,
            statusReadPort =
                object : CompanyProfileDataStatusReadPort {
                    override fun findLatestCollectionStepStatuses(companyId: Long) = steps

                    override fun findPendingProposalFieldTypes(companyId: Long) = pending
                },
            capabilityReadPort =
                object : CompanyConstructionCapabilityReadPort {
                    override fun findEntries(query: CompanyConstructionCapabilityReadQuery) = capabilityDates.map(::capability)

                    override fun countUnmappedObservations(query: CompanyConstructionCapabilityReadQuery) = error("상태 판단에서 쓰지 않는다")

                    override fun findUnlistedRepresentatives(query: CompanyConstructionCapabilityReadQuery) = error("상태 판단에서 쓰지 않는다")
                },
            certificationReadPort = CompanyPublicCertificationReadPort { _, _ -> listOf(manualCertification()) },
            performanceReadPort =
                CompanyPublicProcurementPerformanceReadPort { query ->
                    performanceQueries += query
                    emptyList()
                },
            clock = CLOCK,
        )

    private fun capability(snapshotDate: LocalDate) =
        CompanyConstructionCapabilityReadModel(
            assessmentId = UUID.randomUUID(),
            version = 1L,
            industryId = 1L,
            industryCode = "4989",
            industryName = "업종",
            assessmentSubjectName = "토공사",
            amountKrw = BigDecimal.TEN,
            assessmentYear = 2024,
            representativeLicense = null,
            snapshotDate = snapshotDate,
            provenanceType = CompanyProfileValueSource.AUTO_INITIAL,
        )

    /** 관측일이 없는 수기 확정값이라 확정 시각의 연도(2026)가 자료 연도가 된다. */
    private fun manualCertification() =
        CompanyPublicCertificationReadModel(
            ProcurementCompanyCertificationType.WOMEN_OWNED,
            CompanyProfileCertificationStatus.YES,
            1L,
            CompanyProfileValueSource.ADMIN_MANUAL,
            null,
            OffsetDateTime.parse("2026-02-01T00:00:00Z"),
        )

    private companion object {
        const val ACCOUNT_ID = 42L
        const val COMPANY_ID = 77L
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-12-04T01:00:00Z"), ZoneOffset.UTC)
    }
}
