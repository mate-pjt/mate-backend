package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityAssessmentsResult
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyConstructionCapabilityIndustryResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyConstructionCapabilityAssessmentsUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyCapabilitySummary
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyCapabilitySummaryCandidate
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyCapabilitySummaryPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeDisplayPolicy
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileRepresentativeValue
import kr.co.mate.mate_api.global.exception.CompanyProfileQueryErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/** capability 권한·as-of cutoff·대표 표시·current industry 그룹화를 조정하는 조회 service다. */
@Service
class CompanyConstructionCapabilityQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val readPort: CompanyConstructionCapabilityReadPort,
    private val clock: Clock,
) : GetCompanyConstructionCapabilityAssessmentsUseCase {
    /** 같은 repeatable-read snapshot에서 확정 entry와 unresolved count를 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun get(command: GetCompanyConstructionCapabilityAssessmentsCommand): CompanyConstructionCapabilityAssessmentsResult {
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_VIEW)
        val query = readQuery(command)
        val entries = readPort.findEntries(query)
        if (entries.size > MAX_ENTRIES) limitExceeded()
        val representative =
            CompanyProfileRepresentativeDisplayPolicy.deriveValues(
                entries.map { CompanyProfileRepresentativeValue(it.assessmentId, it.representativeLicense, true) },
            )
        return CompanyConstructionCapabilityAssessmentsResult(
            asOf = command.asOf,
            representativeStatus = representative.status,
            representativeAssessmentId = representative.selectedEntryId,
            summary = summarize(entries, query),
            industries = group(entries),
            unmappedObservationCount = readPort.countUnmappedObservations(query),
        )
    }

    /** 확정 실적에 대표가 없을 때만 실적이 되지 못한 보고서 대표 행을 추가로 읽는다. */
    private fun summarize(
        entries: List<CompanyConstructionCapabilityReadModel>,
        query: CompanyConstructionCapabilityReadQuery,
    ): CompanyCapabilitySummary {
        val unlisted =
            if (entries.any { it.representativeLicense == true }) emptyList() else readPort.findUnlistedRepresentatives(query)
        return CompanyCapabilitySummaryPolicy.summarize(
            entries.map { CompanyCapabilitySummaryCandidate(it.amountKrw, it.assessmentYear, it.representativeLicense) },
            unlisted,
        )
    }

    private fun readQuery(command: GetCompanyConstructionCapabilityAssessmentsCommand): CompanyConstructionCapabilityReadQuery {
        val today = LocalDate.ofInstant(clock.instant(), SEOUL)
        if (command.asOf?.isAfter(today) == true) {
            throw MateException(CompanyProfileQueryErrorCode.FUTURE_AS_OF)
        }
        val cutoff =
            command.asOf
                ?.plusDays(1)
                ?.atStartOfDay(SEOUL)
                ?.minusNanos(POSTGRES_MICROSECOND_NANOS)
                ?.toOffsetDateTime()
        return CompanyConstructionCapabilityReadQuery(command.companyId, command.asOf, cutoff, MAX_ENTRIES + 1)
    }

    private fun group(entries: List<CompanyConstructionCapabilityReadModel>): List<CompanyConstructionCapabilityIndustryResult> =
        entries
            .groupBy { Triple(it.industryCode, it.industryId, it.industryName) }
            .toSortedMap(compareBy<Triple<String, Long, String>>({ it.first }, { it.second }))
            .map { (industry, values) ->
                CompanyConstructionCapabilityIndustryResult(
                    industryId = industry.second,
                    industryCode = industry.first,
                    industryName = industry.third,
                    assessments =
                        values
                            .sortedWith(
                                compareBy(
                                    CompanyConstructionCapabilityReadModel::assessmentSubjectName,
                                    CompanyConstructionCapabilityReadModel::assessmentId,
                                ),
                            ).map(::toResult),
                )
            }

    private fun toResult(value: CompanyConstructionCapabilityReadModel): CompanyConstructionCapabilityAssessmentResult =
        CompanyConstructionCapabilityAssessmentResult(
            assessmentId = value.assessmentId,
            version = value.version,
            assessmentSubjectName = value.assessmentSubjectName,
            amountKrw = value.amountKrw,
            assessmentYear = value.assessmentYear,
            representativeLicense = value.representativeLicense,
            snapshotDate = value.snapshotDate,
            provenanceType = value.provenanceType,
        )

    private fun limitExceeded(): Nothing = throw MateException(CompanyProfileQueryErrorCode.RESULT_LIMIT_EXCEEDED)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val POSTGRES_MICROSECOND_NANOS = 1_000L
        const val MAX_ENTRIES = 500
    }
}
