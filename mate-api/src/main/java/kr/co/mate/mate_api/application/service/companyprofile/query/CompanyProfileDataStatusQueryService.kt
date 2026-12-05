package kr.co.mate.mate_api.application.service.companyprofile.query

import kr.co.mate.mate_api.application.port.input.companymembership.CompanyAuthorizationUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileDataStatusesResult
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileDataStatusesUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyConstructionCapabilityReadQuery
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileDataStatusReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicCertificationReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadPort
import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyPublicProcurementPerformanceReadQuery
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataSection
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataSectionFacts
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus
import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatusPolicy
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** 세 묶음 화면에 보이는 저장값과 최근 수집·대기 제안을 모아 자료 최신 상태 정책에 넘기는 조회 service다. */
@Service
class CompanyProfileDataStatusQueryService(
    private val authorization: CompanyAuthorizationUseCase,
    private val statusReadPort: CompanyProfileDataStatusReadPort,
    private val capabilityReadPort: CompanyConstructionCapabilityReadPort,
    private val certificationReadPort: CompanyPublicCertificationReadPort,
    private val performanceReadPort: CompanyPublicProcurementPerformanceReadPort,
    clock: Clock,
) : GetCompanyProfileDataStatusesUseCase {
    private val policy = CompanyProfileDataStatusPolicy(clock)

    /** 실행·제안·저장값을 같은 repeatable-read snapshot에서 읽어 묶음 사이 판단이 엇갈리지 않게 한다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    override fun get(command: GetCompanyProfileDataStatusesCommand): CompanyProfileDataStatusesResult {
        authorization.requirePermission(command.accountId, command.companyId, CompanyPermission.COMPANY_INFORMATION_VIEW)
        val companyId = command.companyId
        val currentYear = policy.currentYear()
        val steps = statusReadPort.findLatestCollectionStepStatuses(companyId)
        val pendingFieldTypes = statusReadPort.findPendingProposalFieldTypes(companyId)

        fun decide(
            section: CompanyProfileDataSection,
            dataYears: List<Int?>,
        ): CompanyProfileDataStatus =
            policy.decide(
                CompanyProfileDataSectionFacts(
                    latestCollectionStepStatus = steps[section.stepType],
                    hasPendingProposalItem = section.proposalFieldType in pendingFieldTypes,
                    dataYears = dataYears,
                ),
            )

        val capabilityYears =
            capabilityReadPort
                .findEntries(CompanyConstructionCapabilityReadQuery(companyId, null, null, MAX_CAPABILITY_ENTRIES))
                .map { CompanyProfileDataStatusPolicy.capabilityDataYear(it.snapshotDate, it.assessmentYear) }
        val certificationYears =
            certificationReadPort
                .findActive(companyId, MAX_CERTIFICATION_ROWS)
                .map { CompanyProfileDataStatusPolicy.certificationDataYear(it.snapshotDate, it.confirmedAt) }
        val performanceYears =
            performanceReadPort
                .findLatestByYear(CompanyPublicProcurementPerformanceReadQuery(companyId, currentYear, currentYear, currentYear, 1))
                .map { it.basisYear }
        return CompanyProfileDataStatusesResult(
            constructionCapability = decide(CompanyProfileDataSection.CONSTRUCTION_CAPABILITY, capabilityYears),
            publicCertification = decide(CompanyProfileDataSection.PUBLIC_CERTIFICATION, certificationYears),
            publicProcurementPerformance = decide(CompanyProfileDataSection.PUBLIC_PROCUREMENT_PERFORMANCE, performanceYears),
        )
    }

    private companion object {
        /** 화면 조회 service와 같은 상한. 상태 판단은 연도만 보므로 넘쳐도 오류로 만들지 않는다. */
        const val MAX_CAPABILITY_ENTRIES = 500
        const val MAX_CERTIFICATION_ROWS = 3
    }
}
