package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicCertificationsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyPublicProcurementPerformancesCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileCertificationStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeDisplayStatus
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileValueSource
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyUnlistedRepresentative
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationType
import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriodType
import kr.co.mate.mate_api.domain.companyregistration.SignupCompanyEvidenceStatus
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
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

class CompanyProfileQueryServicesTest {
    @Test
    fun `capability는 서울 날짜로 미래를 거부하고 기존 정책으로 representative를 파생한다`() {
        val selectedId = UUID.randomUUID()
        val port = CapabilityPort(listOf(capability(selectedId, true), capability(UUID.randomUUID(), false)))
        val authorization = adminMembership()
        val service = CompanyConstructionCapabilityQueryService(authorization, port, CLOCK)

        val result = service.get(GetCompanyConstructionCapabilityAssessmentsCommand(ACCOUNT_ID, COMPANY_ID, LocalDate.of(2026, 8, 16)))

        assertThat(result.representativeStatus).isEqualTo(CompanyProfileRepresentativeDisplayStatus.SELECTED)
        assertThat(result.representativeAssessmentId).isEqualTo(selectedId)
        assertThat(result.industries.single().assessments).hasSize(2)
        assertThat(result.unmappedObservationCount).isEqualTo(2)
        assertThat(result.summary.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.YES)
        assertThat(port.unlistedCalls).isZero()
        assertThat(port.lastQuery?.cutoff?.offset).isEqualTo(ZoneOffset.ofHours(9))

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyConstructionCapabilityAssessmentsCommand(ACCOUNT_ID, COMPANY_ID, LocalDate.of(2026, 8, 17)))
            }
        assertThat(error.errorCode).isEqualTo(CompanyProfileQueryErrorCode.FUTURE_AS_OF)
        assertThat(authorization.calls).allMatch { it.permission == CompanyPermission.COMPANY_INFORMATION_VIEW }
    }

    @Test
    fun `대표가 실적으로 저장되지 못한 회사도 보고서 대표를 요약에 반영한다`() {
        val port =
            CapabilityPort(
                listOf(capability(UUID.randomUUID(), false), capability(UUID.randomUUID(), false)),
                listOf(CompanyUnlistedRepresentative(BigDecimal("2134000000"))),
            )

        val result =
            CompanyConstructionCapabilityQueryService(adminMembership(), port, CLOCK)
                .get(GetCompanyConstructionCapabilityAssessmentsCommand(ACCOUNT_ID, COMPANY_ID, null))

        assertThat(result.representativeAssessmentId).isNull()
        assertThat(result.summary.amountKrw).isEqualByComparingTo("2134000000")
        assertThat(result.summary.representativeLicenseStatus).isEqualTo(SignupCompanyEvidenceStatus.YES)
    }

    @Test
    fun `certification row 부재 UNKNOWN과 관측 UNKNOWN의 provenance를 구분한다`() {
        val observedAt = OffsetDateTime.parse("2026-08-15T10:00:00+09:00")
        val readPort =
            CompanyPublicCertificationReadPort { _, _ ->
                listOf(
                    CompanyPublicCertificationReadModel(
                        ProcurementCompanyCertificationType.DISABLED_OWNED,
                        CompanyProfileCertificationStatus.UNKNOWN,
                        7L,
                        CompanyProfileValueSource.AUTO_INITIAL,
                        LocalDate.of(2026, 2, 20),
                        observedAt,
                    ),
                )
            }
        val authorization = adminMembership()
        val result =
            CompanyPublicCertificationQueryService(authorization, readPort)
                .get(GetCompanyPublicCertificationsCommand(ACCOUNT_ID, COMPANY_ID))

        assertThat(result.items.map { it.type }).containsExactlyElementsOf(ProcurementCompanyCertificationType.entries)
        assertThat(result.items.first().status).isEqualTo(CompanyProfileCertificationStatus.UNKNOWN)
        assertThat(result.items.first().version).isZero()
        assertThat(result.items.first().source).isNull()
        assertThat(result.items[1].version).isEqualTo(7L)
        assertThat(result.items[1].source).isEqualTo(CompanyProfileValueSource.AUTO_INITIAL)
        assertThat(result.items[1].snapshotDate).isEqualTo(LocalDate.of(2026, 2, 20))
        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_VIEW)
    }

    @Test
    fun `performance는 injected instant의 서울 현재연도로 기본 6년을 조회한다`() {
        var capturedFrom = 0
        var capturedTo = 0
        val readPort =
            CompanyPublicProcurementPerformanceReadPort {
                capturedFrom = it.fromYear
                capturedTo = it.toYear
                emptyList()
            }
        val authorization = adminMembership()
        val result =
            CompanyPublicProcurementPerformanceQueryService(authorization, readPort, CLOCK)
                .get(GetCompanyPublicProcurementPerformancesCommand(ACCOUNT_ID, COMPANY_ID, null, null))

        assertThat(result.fromYear).isEqualTo(2021)
        assertThat(result.toYear).isEqualTo(2026)
        assertThat(capturedFrom).isEqualTo(2021)
        assertThat(capturedTo).isEqualTo(2026)
        assertThat(authorization.calls.single().permission).isEqualTo(CompanyPermission.COMPANY_INFORMATION_VIEW)
    }

    @Test
    fun `capability 501건은 두 번째 unmapped query 없이 bounded error다`() {
        val port = CapabilityPort(List(501) { capability(UUID.randomUUID(), false) })
        val service = CompanyConstructionCapabilityQueryService(adminMembership(), port, CLOCK)

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyConstructionCapabilityAssessmentsCommand(ACCOUNT_ID, COMPANY_ID, null))
            }

        assertThat(error.errorCode).isEqualTo(CompanyProfileQueryErrorCode.RESULT_LIMIT_EXCEEDED)
        assertThat(port.findCalls).isEqualTo(1)
        assertThat(port.unmappedCalls).isZero()
    }

    @Test
    fun `performance 11건은 bounded error다`() {
        val readPort = CompanyPublicProcurementPerformanceReadPort { List(11) { performance() } }
        val service = CompanyPublicProcurementPerformanceQueryService(adminMembership(), readPort, CLOCK)

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyPublicProcurementPerformancesCommand(ACCOUNT_ID, COMPANY_ID, 2017, 2026))
            }

        assertThat(error.errorCode).isEqualTo(CompanyProfileQueryErrorCode.RESULT_LIMIT_EXCEEDED)
    }

    @Test
    fun `capability와 performance cross-company는 read port 호출 전 forbidden이다`() {
        val membershipQuery = adminMembership(companyId = COMPANY_ID + 1)
        val capabilityPort = CapabilityPort(emptyList())
        var performanceReadCalls = 0
        val performancePort =
            CompanyPublicProcurementPerformanceReadPort {
                performanceReadCalls += 1
                emptyList()
            }

        val capabilityError =
            assertThrows<MateException> {
                CompanyConstructionCapabilityQueryService(membershipQuery, capabilityPort, CLOCK)
                    .get(GetCompanyConstructionCapabilityAssessmentsCommand(ACCOUNT_ID, COMPANY_ID, null))
            }
        val performanceError =
            assertThrows<MateException> {
                CompanyPublicProcurementPerformanceQueryService(membershipQuery, performancePort, CLOCK)
                    .get(GetCompanyPublicProcurementPerformancesCommand(ACCOUNT_ID, COMPANY_ID, null, null))
            }

        assertThat(capabilityError.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(performanceError.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(capabilityPort.findCalls).isZero()
        assertThat(capabilityPort.unmappedCalls).isZero()
        assertThat(performanceReadCalls).isZero()
    }

    @Test
    fun `cross-company ADMIN은 기존 membership forbidden이고 금액 read model 문자열은 redacted다`() {
        val membershipQuery = adminMembership(companyId = COMPANY_ID + 1)
        val service = CompanyPublicCertificationQueryService(membershipQuery, CompanyPublicCertificationReadPort { _, _ -> emptyList() })

        val error =
            assertThrows<MateException> {
                service.get(GetCompanyPublicCertificationsCommand(ACCOUNT_ID, COMPANY_ID))
            }

        assertThat(error.errorCode).isEqualTo(CompanyMembershipErrorCode.COMPANY_ROLE_FORBIDDEN)
        assertThat(capability(UUID.randomUUID(), true).toString()).doesNotContain("amountKrw", "지반조성", "토공")
    }

    private class CapabilityPort(
        private val entries: List<CompanyConstructionCapabilityReadModel>,
        private val unlisted: List<CompanyUnlistedRepresentative> = emptyList(),
    ) : CompanyConstructionCapabilityReadPort {
        var lastQuery: CompanyConstructionCapabilityReadQuery? = null
        var findCalls: Int = 0
        var unmappedCalls: Int = 0
        var unlistedCalls: Int = 0

        override fun findEntries(query: CompanyConstructionCapabilityReadQuery): List<CompanyConstructionCapabilityReadModel> {
            lastQuery = query
            findCalls += 1
            return entries
        }

        override fun countUnmappedObservations(query: CompanyConstructionCapabilityReadQuery): Int {
            unmappedCalls += 1
            return 2
        }

        override fun findUnlistedRepresentatives(query: CompanyConstructionCapabilityReadQuery): List<CompanyUnlistedRepresentative> {
            unlistedCalls += 1
            return unlisted
        }
    }

    private fun adminMembership(companyId: Long = COMPANY_ID): RecordingCompanyAuthorization = RecordingCompanyAuthorization(companyId)

    private fun capability(
        id: UUID,
        representative: Boolean?,
    ) = CompanyConstructionCapabilityReadModel(
        assessmentId = id,
        version = 1L,
        industryId = 1,
        industryCode = "4989",
        industryName = "지반조성ㆍ포장공사업",
        assessmentSubjectName = id.toString(),
        amountKrw = BigDecimal.TEN,
        assessmentYear = null,
        representativeLicense = representative,
        snapshotDate = LocalDate.of(2026, 2, 20),
        provenanceType = CompanyProfileValueSource.AUTO_INITIAL,
    )

    private fun performance() =
        CompanyPublicProcurementPerformanceReadModel(
            basisYear = 2026,
            periodType = PublicProcurementPerformancePeriodType.CURRENT_YTD,
            periodStart = LocalDate.of(2026, 1, 1),
            periodEnd = LocalDate.of(2026, 8, 31),
            constructionContractCount = BigDecimal.ONE,
            constructionContractAmountKrw = BigDecimal.TEN,
            linkSystemName = "전체",
            observedAt = NOW,
        )

    private companion object {
        const val ACCOUNT_ID = 7L
        const val COMPANY_ID = 9L
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-16T00:30:00+09:00")
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-08-15T15:30:00Z"), ZoneOffset.UTC)
    }
}
