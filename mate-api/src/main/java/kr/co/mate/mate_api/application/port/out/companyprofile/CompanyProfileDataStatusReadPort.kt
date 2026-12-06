package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepStatus
import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentStepType
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalFieldType

/** 자료 최신 상태 판단에 필요한 수집 실행과 결정 대기 제안만 읽는 경계다. */
interface CompanyProfileDataStatusReadPort {
    /**
     * @param companyId 대상 회사
     * @return 회사의 취소되지 않은 가장 최근 수집 실행의 단계 종류별 상태. 그런 실행이 없으면 빈 map.
     *   수집 실행은 재조회(ADMIN_REFRESH)와 이 회사를 등록할 때 쓴 가입 수집(SIGNUP)을 모두 포함한다.
     */
    fun findLatestCollectionStepStatuses(companyId: Long): Map<CompanyProfileEnrichmentStepType, CompanyProfileEnrichmentStepStatus>

    /**
     * @param companyId 대상 회사
     * @return 아직 결정할 수 있는 제안(PENDING, PARTIALLY_DECIDED) 안에 PENDING 항목이 있는 제안 종류. 없으면 빈 집합
     */
    fun findPendingProposalFieldTypes(companyId: Long): Set<CompanyProfileProposalFieldType>
}
