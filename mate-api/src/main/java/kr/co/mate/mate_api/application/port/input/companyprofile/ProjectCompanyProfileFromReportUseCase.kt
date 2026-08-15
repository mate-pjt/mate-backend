package kr.co.mate.mate_api.application.port.input.companyprofile

import java.util.UUID

/** 비동기 작업자가 authoritative report snapshot을 기존 회사 한 곳에 projection하는 내부 use case다. */
fun interface ProjectCompanyProfileFromReportUseCase {
    /** 회사 단위 lock과 transaction으로 initial effective·provenance·proposal을 반영한다. */
    fun project(command: ProjectCompanyProfileFromReportCommand): ProjectCompanyProfileFromReportResult
}

/** 한 report snapshot과 exact business-number 대상 회사의 projection 요청이다. */
data class ProjectCompanyProfileFromReportCommand(
    val snapshotId: UUID,
    val companyId: Long,
) {
    init {
        require(companyId > 0L) { "Projection company ID must be positive" }
    }
}

/** 회사별 report projection 처리 결과를 비동기 호출자에 노출하는 안전한 결과다. */
data class ProjectCompanyProfileFromReportResult(
    val outcome: CompanyProfileReportProjectionOutcome,
    val initialValueCount: Int,
    val provenanceCount: Int,
    val proposalItemCount: Int,
)

/** 동일·과거 snapshot과 실제 반영 결과를 구분한다. */
enum class CompanyProfileReportProjectionOutcome {
    PROJECTED,
    REPLAYED,
    STALE,
    COMPANY_NOT_FOUND,
}
