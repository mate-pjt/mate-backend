package kr.co.mate.mate_api.domain.companyprofile.report

/** 조달업체 보고서 snapshot의 처리 상태와 authoritative visibility를 표현한다. */
enum class ProcurementCompanyReportSnapshotStatus(
    val terminal: Boolean,
    val authoritative: Boolean,
) {
    RECEIVED(false, false),
    PROCESSING(false, false),
    PROCESSED(true, true),
    PARTIALLY_PROCESSED(true, false),
    FAILED(true, false),
}

/** 최종 row 집계로 authoritative 여부가 포함된 terminal 상태를 결정한다. */
object ProcurementCompanyReportSnapshotPolicy {
    /** 유효 row가 없으면 실패하고, row failure가 있으면 partial로 마무리한다. */
    fun terminalStatus(
        successRowCount: Int,
        failureRowCount: Int,
    ): ProcurementCompanyReportSnapshotStatus =
        when {
            successRowCount <= 0 -> ProcurementCompanyReportSnapshotStatus.FAILED
            failureRowCount > 0 -> ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED
            else -> ProcurementCompanyReportSnapshotStatus.PROCESSED
        }
}
