package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCapabilityObservation
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyCertificationObservation
import java.time.OffsetDateTime
import java.util.UUID

/** snapshot company와 capability/certification/failure observation을 저장하는 output port다. */
fun interface ProcurementCompanyReportObservationWritePort {
    /** DB의 기존 snapshot observation을 기준으로 batch row를 dedupe·충돌 판정하여 저장한다. */
    fun write(command: WriteProcurementCompanyReportObservationsCommand): ProcurementCompanyReportBatchWriteResult
}

/** snapshot 하나에 batch transaction으로 판정·저장할 row candidate와 선행 failure 묶음이다. */
data class WriteProcurementCompanyReportObservationsCommand(
    val snapshotId: UUID,
    val rows: List<ProcurementCompanyReportRowWriteModel>,
    val failures: List<ProcurementCompanyReportFailureWriteModel>,
    val createdAt: OffsetDateTime,
) {
    /** 회사 식별정보와 원문 관측값을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "WriteProcurementCompanyReportObservationsCommand(snapshotId=$snapshotId, rowCount=${rows.size}, " +
            "failureCount=${failures.size}, observations=[REDACTED])"
}

/** report row 하나의 company identity와 capability/certification candidate를 전달한다. */
data class ProcurementCompanyReportRowWriteModel(
    val businessNumber: String,
    val rawCompanyName: String?,
    val rawCompanyType: String?,
    val capability: ProcurementCompanyCapabilityObservation,
    val certifications: List<ProcurementCompanyCertificationObservation>,
) {
    /** 회사 식별정보와 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String = "ProcurementCompanyReportRowWriteModel(certificationCount=${certifications.size}, row=[REDACTED])"
}

/** 복구 가능한 row 오류의 비식별 bounded evidence다. */
data class ProcurementCompanyReportFailureWriteModel(
    val sourceRowNumber: Int,
    val errorCode: String,
    val fieldName: String?,
    val failureMessage: String,
    val evidenceDigestPrefix: String?,
)

/** 한 DB batch가 확정한 row 분류와 새 company 수다. */
data class ProcurementCompanyReportBatchWriteResult(
    val totalRowCount: Int,
    val successRowCount: Int,
    val failureRowCount: Int,
    val duplicateRowCount: Int,
    val newCompanyCount: Int,
) {
    init {
        require(totalRowCount == successRowCount + failureRowCount + duplicateRowCount)
        require(listOf(totalRowCount, successRowCount, failureRowCount, duplicateRowCount, newCompanyCount).all { it >= 0 })
    }
}
