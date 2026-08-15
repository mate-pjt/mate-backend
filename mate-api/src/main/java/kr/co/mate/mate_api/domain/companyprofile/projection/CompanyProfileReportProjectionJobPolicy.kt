package kr.co.mate.mate_api.domain.companyprofile.projection

import kr.co.mate.mate_api.domain.companyprofile.CompanyProfileEnrichmentPolicy
import java.time.OffsetDateTime

/** report fan-out page의 재시도 시각과 terminal 상태를 결정하는 순수 정책이다. */
object CompanyProfileReportProjectionJobPolicy {
    const val MAX_PAGE_ATTEMPTS: Int = CompanyProfileEnrichmentPolicy.MAX_ATTEMPTS

    /** 완료된 page 시도 번호에 맞는 5/10/15초 재시도 시각을 반환한다. */
    fun nextAttemptAt(
        completedAttempt: Int,
        failedAt: OffsetDateTime,
    ): OffsetDateTime? = CompanyProfileEnrichmentPolicy.nextAttemptAt(completedAttempt, failedAt)

    /** 고정 upper bound까지 도달했을 때 failure 존재 여부로 완료 상태를 결정한다. */
    fun terminalStatus(failedCompanyCount: Int): CompanyProfileReportProjectionJobStatus =
        if (failedCompanyCount == 0) {
            CompanyProfileReportProjectionJobStatus.COMPLETED
        } else {
            CompanyProfileReportProjectionJobStatus.PARTIALLY_COMPLETED
        }
}
