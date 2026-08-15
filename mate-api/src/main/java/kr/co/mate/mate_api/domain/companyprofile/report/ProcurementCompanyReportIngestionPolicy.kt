package kr.co.mate.mate_api.domain.companyprofile.report

import java.time.Clock
import java.time.LocalDate

/** 업로드 metadata를 실제 보고서 내용 추정 없이 제한하고 안전하게 보존하는 정책이다. */
class ProcurementCompanyReportIngestionPolicy(
    private val clock: Clock,
) {
    /** report name과 D-1 이하 snapshot date를 검증한다. */
    fun validateMetadata(
        reportName: String,
        snapshotDate: LocalDate,
    ) {
        require(reportName.isNotBlank() && reportName.length <= MAX_REPORT_NAME_LENGTH) {
            "Report name must be between 1 and 200 characters"
        }
        require(!snapshotDate.isAfter(LocalDate.now(clock).minusDays(1))) {
            "Snapshot date must not be after the previous day"
        }
    }

    /** 경로와 control character를 제거한 bounded basename만 metadata로 남긴다. */
    fun safeOriginalFilename(originalFilename: String?): String {
        val basename =
            originalFilename
                ?.substringAfterLast('/')
                ?.substringAfterLast('\\')
                ?.filterNot(Char::isISOControl)
                ?.trim()
                .orEmpty()
                .take(MAX_FILENAME_LENGTH)
        return basename.ifBlank { DEFAULT_FILENAME }
    }

    private companion object {
        const val MAX_REPORT_NAME_LENGTH = 200
        const val MAX_FILENAME_LENGTH = 255
        const val DEFAULT_FILENAME = "procurement-company-report.tsv"
    }
}
