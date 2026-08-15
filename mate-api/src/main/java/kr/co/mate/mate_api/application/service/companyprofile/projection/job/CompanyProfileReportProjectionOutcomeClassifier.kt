package kr.co.mate.mate_api.application.service.companyprofile.projection.job

import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileReportProjectionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.ProjectCompanyProfileFromReportResult
import kr.co.mate.mate_api.global.exception.CompanyProfileProjectionErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component

/** 회사 projection 결과와 bounded source anomaly만 fan-out outcome으로 분류하는 순수 정책이다. */
@Component
class CompanyProfileReportProjectionOutcomeClassifier {
    /** idempotent projection 결과를 처리·benign skip으로 분류한다. */
    fun classify(result: ProjectCompanyProfileFromReportResult): CompanyProfileReportProjectionCompanyOutcome =
        when (result.outcome) {
            CompanyProfileReportProjectionOutcome.PROJECTED,
            CompanyProfileReportProjectionOutcome.REPLAYED,
            CompanyProfileReportProjectionOutcome.STALE,
            -> CompanyProfileReportProjectionCompanyOutcome.PROCESSED

            CompanyProfileReportProjectionOutcome.COMPANY_NOT_FOUND -> CompanyProfileReportProjectionCompanyOutcome.BENIGN_SKIP
        }

    /** bounded source anomaly만 회사 단위 failure로 두고 나머지는 page retry로 분류한다. */
    fun classify(exception: RuntimeException): CompanyProfileReportProjectionCompanyOutcome =
        if (exception is MateException && exception.errorCode == CompanyProfileProjectionErrorCode.SOURCE_LIMIT_EXCEEDED) {
            CompanyProfileReportProjectionCompanyOutcome.SOURCE_ANOMALY
        } else {
            CompanyProfileReportProjectionCompanyOutcome.RETRY_PAGE
        }
}

/** fan-out orchestrator가 회사별 결과를 처리하는 범주다. */
enum class CompanyProfileReportProjectionCompanyOutcome {
    PROCESSED,
    BENIGN_SKIP,
    SOURCE_ANOMALY,
    RETRY_PAGE,
}
