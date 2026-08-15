package kr.co.mate.mate_api.application.port.out.companyprofile

import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** snapshot fingerprint와 idempotency ledger 및 fenced lifecycle을 저장하는 output port다. */
interface ProcurementCompanyReportSnapshotPersistencePort {
    /** Idempotency-Key에 이미 연결된 semantic upload request를 조회한다. */
    fun findUploadRequest(idempotencyKey: UUID): ProcurementCompanyReportUploadRequestReadModel?

    /** report name/date/digest가 같은 snapshot을 조회한다. */
    fun findByFingerprint(fingerprint: ProcurementCompanyReportFingerprint): ProcurementCompanyReportSnapshotReadModel?

    /** lifecycle 응답을 위해 snapshot을 ID로 조회한다. */
    fun findById(snapshotId: UUID): ProcurementCompanyReportSnapshotReadModel?

    /** fingerprint 충돌 시 아무것도 덮어쓰지 않고 RECEIVED snapshot을 삽입한다. */
    fun insertSnapshot(command: InsertProcurementCompanyReportSnapshotCommand): Boolean

    /** Idempotency-Key 충돌 시 기존 ledger를 덮어쓰지 않고 request를 연결한다. */
    fun bindUploadRequest(command: BindProcurementCompanyReportUploadRequestCommand): Boolean

    /** expected RECEIVED 상태만 PROCESSING으로 전이한다. */
    fun markProcessing(
        snapshotId: UUID,
        expectedStatus: ProcurementCompanyReportSnapshotStatus,
        startedAt: OffsetDateTime,
    ): Boolean

    /** expected PROCESSING 상태만 terminal 결과로 전이한다. */
    fun finalizeSnapshot(command: FinalizeProcurementCompanyReportSnapshotCommand): Boolean

    /** downstream 기준이 될 수 있는 최신 PROCESSED snapshot만 조회한다. */
    fun findLatestAuthoritative(reportName: String): ProcurementCompanyReportSnapshotReadModel?
}

/** 같은 보고서를 식별하는 filename 제외 semantic fingerprint다. */
data class ProcurementCompanyReportFingerprint(
    val reportName: String,
    val snapshotDate: LocalDate,
    val contentSha256: String,
) {
    /** digest 원문을 문자열 출력에서 숨긴다. */
    override fun toString(): String =
        "ProcurementCompanyReportFingerprint(reportName=[REDACTED], snapshotDate=$snapshotDate, digest=[REDACTED])"
}

/** RECEIVED snapshot 삽입 값이다. */
data class InsertProcurementCompanyReportSnapshotCommand(
    val snapshotId: UUID,
    val source: String,
    val fingerprint: ProcurementCompanyReportFingerprint,
    val originalFilename: String,
    val uploadedAt: OffsetDateTime,
) {
    /** filename과 digest가 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "InsertProcurementCompanyReportSnapshotCommand(snapshotId=$snapshotId, source=$source, metadata=[REDACTED])"
}

/** 멱등 key를 semantic fingerprint와 snapshot에 연결하는 값이다. */
data class BindProcurementCompanyReportUploadRequestCommand(
    val idempotencyKey: UUID,
    val snapshotId: UUID,
    val fingerprint: ProcurementCompanyReportFingerprint,
    val createdAt: OffsetDateTime,
) {
    /** digest가 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "BindProcurementCompanyReportUploadRequestCommand(idempotencyKey=$idempotencyKey, snapshotId=$snapshotId, " +
            "fingerprint=[REDACTED])"
}

/** terminal snapshot count와 실패 정보를 CAS 전이에 전달하는 값이다. */
data class FinalizeProcurementCompanyReportSnapshotCommand(
    val snapshotId: UUID,
    val expectedStatus: ProcurementCompanyReportSnapshotStatus,
    val terminalStatus: ProcurementCompanyReportSnapshotStatus,
    val totalRowCount: Int,
    val successRowCount: Int,
    val failureRowCount: Int,
    val duplicateRowCount: Int,
    val companyCount: Int,
    val failureCode: String?,
    val failureMessage: String?,
    val processedAt: OffsetDateTime,
)

/** DB에 연결된 idempotency request와 semantic fingerprint다. */
data class ProcurementCompanyReportUploadRequestReadModel(
    val idempotencyKey: UUID,
    val snapshotId: UUID,
    val fingerprint: ProcurementCompanyReportFingerprint,
)

/** application에 반환하는 bounded snapshot lifecycle read model이다. */
data class ProcurementCompanyReportSnapshotReadModel(
    val id: UUID,
    val fingerprint: ProcurementCompanyReportFingerprint,
    val status: ProcurementCompanyReportSnapshotStatus,
    val totalRowCount: Int,
    val successRowCount: Int,
    val failureRowCount: Int,
    val duplicateRowCount: Int,
    val companyCount: Int,
) {
    /** digest가 문자열 출력으로 노출되지 않게 한다. */
    override fun toString(): String =
        "ProcurementCompanyReportSnapshotReadModel(id=$id, status=$status, totalRowCount=$totalRowCount, " +
            "successRowCount=$successRowCount, failureRowCount=$failureRowCount, duplicateRowCount=$duplicateRowCount, " +
            "companyCount=$companyCount, fingerprint=[REDACTED])"
}
