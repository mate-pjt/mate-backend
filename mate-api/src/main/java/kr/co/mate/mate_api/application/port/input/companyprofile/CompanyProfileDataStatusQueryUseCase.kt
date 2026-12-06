package kr.co.mate.mate_api.application.port.input.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.query.CompanyProfileDataStatus

/** 회사 정보 조회 권한이 있는 구성원에게 세 묶음의 자료 최신 상태를 알려 주는 경계다. */
fun interface GetCompanyProfileDataStatusesUseCase {
    /**
     * 회사 정보 조회 권한을 확인한 뒤 묶음마다 상태 하나를 판단한다. 외부 수집은 시작하지 않는다.
     *
     * @param command 인증 주체와 대상 회사
     * @return 시공능력평가·공공 인증·공사실적 상태. 표시할 것이 없으면 NONE
     * 회사 소속이나 회사 정보 조회 권한이 없으면 기존 회사 권한 오류(MateException)로 실패한다.
     */
    fun get(command: GetCompanyProfileDataStatusesCommand): CompanyProfileDataStatusesResult
}

/** 상태를 조회할 인증 주체와 회사다. */
data class GetCompanyProfileDataStatusesCommand(
    val accountId: Long,
    val companyId: Long,
)

/** 회사 정보 화면의 세 묶음별 자료 최신 상태다. */
data class CompanyProfileDataStatusesResult(
    val constructionCapability: CompanyProfileDataStatus,
    val publicCertification: CompanyProfileDataStatus,
    val publicProcurementPerformance: CompanyProfileDataStatus,
)
