package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.statistics.PublicProcurementPerformancePeriod

/** 완료된 source run의 exact 완료연도 SUCCESS observation만 재사용하는 조회 경계다. */
fun interface CompletedProcurementPerformanceReusePort {
    /** 업체번호를 새 table에 복제하지 않고 기존 run target join으로 최대 다섯 기간을 검증한다. */
    fun findReusable(command: FindReusableProcurementPerformanceCommand): List<ReusableProcurementPerformanceObservation>
}

/** 현재 claim target과 완료연도 후보를 묶은 bounded cache 조회 조건이다. */
data class FindReusableProcurementPerformanceCommand(
    val claim: CompanyProfileEnrichmentStepClaim,
    val businessNumber: CompanyProfileEnrichmentTargetBusinessNumber,
    val completedPeriods: List<PublicProcurementPerformancePeriod>,
) {
    init {
        require(completedPeriods.size <= 5) { "Reusable performance period query must be bounded" }
    }

    override fun toString(): String =
        "FindReusableProcurementPerformanceCommand(claim=$claim, businessNumber=[REDACTED], periodCount=${completedPeriods.size})"
}
