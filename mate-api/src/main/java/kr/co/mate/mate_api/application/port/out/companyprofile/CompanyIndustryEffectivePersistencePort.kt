package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryMembershipCurrent
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryMembershipProvenanceMatch
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCandidate
import kr.co.mate.mate_api.domain.companyprofile.industry.CompanyIndustryRepresentativeCurrent
import java.time.OffsetDateTime
import java.util.UUID

/** 기존 company_industries를 변경하지 않고 current lock과 same-value provenance만 소유한다. */
interface CompanyIndustryMembershipPersistencePort {
    /** active membership을 bounded row lock으로 읽는다. */
    fun findActiveForUpdate(companyId: Long): List<CompanyIndustryMembershipCurrent>

    /** same-value로 확인된 관측 provenance만 append한다. */
    fun addProvenances(
        companyId: Long,
        matches: List<CompanyIndustryMembershipProvenanceMatch>,
        now: OffsetDateTime,
    )
}

/** legacy primary에서 만든 대표 상태를 잠그고 같은 상태의 NARA 근거만 append하는 경계다. */
interface CompanyIndustryRepresentativePersistencePort {
    /** 기존 대표 상태를 잠그거나 legacy primary에서 결정적으로 초기화한다. */
    fun lockOrCreate(
        companyId: Long,
        now: OffsetDateTime,
    ): CompanyIndustryRepresentativeCurrent

    /** same-value 대표 관측 provenance를 append한다. */
    fun addProvenance(command: AddCompanyIndustryRepresentativeProvenanceCommand)
}

/** 대표 상태를 뒷받침하는 NARA 관측을 저장하는 명령이다. */
data class AddCompanyIndustryRepresentativeProvenanceCommand(
    val companyId: Long,
    val runId: UUID,
    val stepId: UUID,
    val candidate: CompanyIndustryRepresentativeCandidate,
    val observedAt: OffsetDateTime,
    val now: OffsetDateTime,
)
