package kr.co.mate.mate_api.application.port.out.companyprofile

/** 고정 upper bound 안의 활성 등록 회사를 bounded keyset page로 읽는 경계다. */
fun interface CompanyProfileReportProjectionTargetPort {
    /** cursor 초과·고정 upper bound 이하의 활성 등록 회사 ID를 최대 limit개 반환한다. */
    fun findActiveRegisteredCompanyIds(
        afterCompanyId: Long,
        upperBoundCompanyId: Long,
        limit: Int,
    ): List<Long>
}
