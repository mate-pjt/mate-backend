package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.application.port.out.companyprofile.BindProcurementCompanyReportUploadRequestCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.FinalizeProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportUploadRequestReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_SNAPSHOTS
import kr.co.mate.mate_api.generated.jooq.tables.references.PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.jooq.DSLContext
import org.jooq.Record
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.util.UUID

/** report snapshot idempotency ledger와 expected-status lifecycle CAS를 구현하는 jOOQ adapter다. */
@Repository
class ProcurementCompanyReportSnapshotPersistenceAdapter(
    private val dsl: DSLContext,
) : ProcurementCompanyReportSnapshotPersistencePort {
    override fun findUploadRequest(idempotencyKey: UUID): ProcurementCompanyReportUploadRequestReadModel? =
        dsl
            .select(
                PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.IDEMPOTENCY_KEY,
                PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_ID,
                PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.REPORT_NAME,
                PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_DATE,
                PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.CONTENT_SHA256,
            ).from(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS)
            .where(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.IDEMPOTENCY_KEY.eq(idempotencyKey))
            .limit(1)
            .fetchOne()
            ?.let(::toUploadRequest)

    override fun findByFingerprint(fingerprint: ProcurementCompanyReportFingerprint): ProcurementCompanyReportSnapshotReadModel? =
        snapshotSelect()
            .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME.eq(fingerprint.reportName))
            .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE.eq(fingerprint.snapshotDate))
            .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CONTENT_SHA256.eq(fingerprint.contentSha256))
            .limit(1)
            .fetchOne()
            ?.let(::toSnapshot)

    override fun findById(snapshotId: UUID): ProcurementCompanyReportSnapshotReadModel? =
        snapshotSelect()
            .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(snapshotId))
            .limit(1)
            .fetchOne()
            ?.let(::toSnapshot)

    override fun insertSnapshot(command: InsertProcurementCompanyReportSnapshotCommand): Boolean =
        dsl
            .insertInto(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID, command.snapshotId)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SOURCE, command.source)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME, command.fingerprint.reportName)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE, command.fingerprint.snapshotDate)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ORIGINAL_FILENAME, command.originalFilename)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CONTENT_SHA256, command.fingerprint.contentSha256)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS, ProcurementCompanyReportSnapshotStatus.RECEIVED.name)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.UPLOADED_AT, command.uploadedAt)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CREATED_AT, command.uploadedAt)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.UPDATED_AT, command.uploadedAt)
            .onConflict(
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CONTENT_SHA256,
            ).doNothing()
            .execute() == 1

    override fun bindUploadRequest(command: BindProcurementCompanyReportUploadRequestCommand): Boolean =
        dsl
            .insertInto(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.IDEMPOTENCY_KEY, command.idempotencyKey)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_ID, command.snapshotId)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.REPORT_NAME, command.fingerprint.reportName)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_DATE, command.fingerprint.snapshotDate)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.CONTENT_SHA256, command.fingerprint.contentSha256)
            .set(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.CREATED_AT, command.createdAt)
            .onConflict(PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.IDEMPOTENCY_KEY)
            .doNothing()
            .execute() == 1

    override fun markProcessing(
        snapshotId: UUID,
        expectedStatus: ProcurementCompanyReportSnapshotStatus,
        startedAt: OffsetDateTime,
    ): Boolean =
        dsl
            .update(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS, ProcurementCompanyReportSnapshotStatus.PROCESSING.name)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSING_STARTED_AT, startedAt)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.UPDATED_AT, startedAt)
            .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(snapshotId))
            .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(expectedStatus.name))
            .execute() == 1

    override fun finalizeSnapshot(command: FinalizeProcurementCompanyReportSnapshotCommand): Boolean =
        dsl
            .update(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS, command.terminalStatus.name)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.TOTAL_ROW_COUNT, command.totalRowCount)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SUCCESS_ROW_COUNT, command.successRowCount)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.FAILURE_ROW_COUNT, command.failureRowCount)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.DUPLICATE_ROW_COUNT, command.duplicateRowCount)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.COMPANY_COUNT, command.companyCount)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.FAILURE_CODE, command.failureCode)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.FAILURE_MESSAGE, command.failureMessage)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT, command.processedAt)
            .set(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.UPDATED_AT, command.processedAt)
            .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID.eq(command.snapshotId))
            .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(command.expectedStatus.name))
            .execute() == 1

    override fun findLatestAuthoritative(reportName: String): ProcurementCompanyReportSnapshotReadModel? =
        snapshotSelect()
            .where(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME.eq(reportName))
            .and(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS.eq(ProcurementCompanyReportSnapshotStatus.PROCESSED.name))
            .orderBy(
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE.desc(),
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.PROCESSED_AT.desc(),
            ).limit(1)
            .fetchOne()
            ?.let(::toSnapshot)

    private fun snapshotSelect() =
        dsl
            .select(
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CONTENT_SHA256,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.TOTAL_ROW_COUNT,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SUCCESS_ROW_COUNT,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.FAILURE_ROW_COUNT,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.DUPLICATE_ROW_COUNT,
                PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.COMPANY_COUNT,
            ).from(PROCUREMENT_COMPANY_REPORT_SNAPSHOTS)

    private fun toUploadRequest(record: Record): ProcurementCompanyReportUploadRequestReadModel =
        ProcurementCompanyReportUploadRequestReadModel(
            idempotencyKey = required(record[PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.IDEMPOTENCY_KEY], "보고서 upload key가 없습니다."),
            snapshotId = required(record[PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_ID], "보고서 snapshot ID가 없습니다."),
            fingerprint =
                ProcurementCompanyReportFingerprint(
                    reportName = required(record[PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.REPORT_NAME], "보고서 이름이 없습니다."),
                    snapshotDate = required(record[PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.SNAPSHOT_DATE], "보고서 기준일이 없습니다."),
                    contentSha256 = required(record[PROCUREMENT_COMPANY_REPORT_UPLOAD_REQUESTS.CONTENT_SHA256], "보고서 digest가 없습니다."),
                ),
        )

    private fun toSnapshot(record: Record): ProcurementCompanyReportSnapshotReadModel =
        ProcurementCompanyReportSnapshotReadModel(
            id = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.ID], "보고서 snapshot ID가 없습니다."),
            fingerprint =
                ProcurementCompanyReportFingerprint(
                    reportName = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.REPORT_NAME], "보고서 이름이 없습니다."),
                    snapshotDate = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SNAPSHOT_DATE], "보고서 기준일이 없습니다."),
                    contentSha256 = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.CONTENT_SHA256], "보고서 digest가 없습니다."),
                ),
            status = enumValue(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.STATUS], "보고서 snapshot 상태가 올바르지 않습니다."),
            totalRowCount = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.TOTAL_ROW_COUNT], "보고서 전체 row 수가 없습니다."),
            successRowCount = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.SUCCESS_ROW_COUNT], "보고서 성공 row 수가 없습니다."),
            failureRowCount = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.FAILURE_ROW_COUNT], "보고서 실패 row 수가 없습니다."),
            duplicateRowCount = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.DUPLICATE_ROW_COUNT], "보고서 중복 row 수가 없습니다."),
            companyCount = required(record[PROCUREMENT_COMPANY_REPORT_SNAPSHOTS.COMPANY_COUNT], "보고서 회사 수가 없습니다."),
        )

    private fun <T : Any> required(
        value: T?,
        message: String,
    ): T = value ?: persistenceError(message)

    private inline fun <reified T : Enum<T>> enumValue(
        value: String?,
        message: String,
    ): T = runCatching { enumValueOf<T>(required(value, message)) }.getOrElse { persistenceError(message) }

    private fun persistenceError(message: String): Nothing = throw MateException(GlobalErrorCode.INTERNAL_SERVER_ERROR, message)
}
