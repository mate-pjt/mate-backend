package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.out.companyprofile.CompanyProfileReportProjectionJobPort
import kr.co.mate.mate_api.application.port.out.companyprofile.FinalizeProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.domain.companyprofile.projection.AuthoritativeReportSnapshotProcessedFact
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotPolicy
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** PROCESSING snapshot의 count와 terminal status만 짧은 CAS transaction으로 완료한다. */
@Service
class FinalizeProcurementCompanyReportSnapshotService(
    private val snapshotPort: ProcurementCompanyReportSnapshotPersistencePort,
    private val projectionJobPort: CompanyProfileReportProjectionJobPort,
    private val clock: Clock,
) {
    /** 이미 저장된 batch count에 맞는 terminal 상태로 expected PROCESSING row만 전이한다. */
    @Transactional
    fun complete(
        snapshotId: UUID,
        summary: ProcurementCompanyReportIngestionSummary,
    ): ProcurementCompanyReportSnapshotReadModel {
        val now = OffsetDateTime.now(clock)
        val terminalStatus =
            ProcurementCompanyReportSnapshotPolicy.terminalStatus(summary.successRowCount, summary.failureRowCount)
        val failed = terminalStatus == ProcurementCompanyReportSnapshotStatus.FAILED
        val transitioned =
            snapshotPort.finalizeSnapshot(
                FinalizeProcurementCompanyReportSnapshotCommand(
                    snapshotId = snapshotId,
                    expectedStatus = ProcurementCompanyReportSnapshotStatus.PROCESSING,
                    terminalStatus = terminalStatus,
                    totalRowCount = summary.totalRowCount,
                    successRowCount = summary.successRowCount,
                    failureRowCount = summary.failureRowCount,
                    duplicateRowCount = summary.duplicateRowCount,
                    companyCount = summary.companyCount,
                    failureCode = if (failed) "NO_VALID_ROWS" else null,
                    failureMessage = if (failed) "유효한 보고서 row가 없습니다." else null,
                    processedAt = now,
                ),
            )
        if (!transitioned) stateConflict()
        if (terminalStatus == ProcurementCompanyReportSnapshotStatus.PROCESSED) {
            projectionJobPort.record(
                AuthoritativeReportSnapshotProcessedFact(
                    snapshotId = snapshotId,
                    processedAt = now,
                ),
            )
        }
        return requiredSnapshot(snapshotId)
    }

    /** 이미 commit된 batch count와 안전한 실패 정보로 PROCESSING snapshot을 FAILED 처리한다. */
    @Transactional
    fun fail(
        snapshotId: UUID,
        failureCode: String,
        failureMessage: String,
        committedSummary: ProcurementCompanyReportIngestionSummary,
    ): ProcurementCompanyReportSnapshotReadModel {
        val now = OffsetDateTime.now(clock)
        val transitioned =
            snapshotPort.finalizeSnapshot(
                FinalizeProcurementCompanyReportSnapshotCommand(
                    snapshotId = snapshotId,
                    expectedStatus = ProcurementCompanyReportSnapshotStatus.PROCESSING,
                    terminalStatus = ProcurementCompanyReportSnapshotStatus.FAILED,
                    totalRowCount = committedSummary.totalRowCount,
                    successRowCount = committedSummary.successRowCount,
                    failureRowCount = committedSummary.failureRowCount,
                    duplicateRowCount = committedSummary.duplicateRowCount,
                    companyCount = committedSummary.companyCount,
                    failureCode = failureCode.take(MAX_FAILURE_CODE_LENGTH),
                    failureMessage = failureMessage.take(MAX_FAILURE_MESSAGE_LENGTH),
                    processedAt = now,
                ),
            )
        if (!transitioned) stateConflict()
        return requiredSnapshot(snapshotId)
    }

    private fun requiredSnapshot(snapshotId: UUID): ProcurementCompanyReportSnapshotReadModel =
        snapshotPort.findById(snapshotId) ?: stateConflict()

    private fun stateConflict(): Nothing = throw MateException(ProcurementCompanyReportErrorCode.SNAPSHOT_STATE_CONFLICT)

    private companion object {
        const val MAX_FAILURE_CODE_LENGTH = 60
        const val MAX_FAILURE_MESSAGE_LENGTH = 300
    }
}
