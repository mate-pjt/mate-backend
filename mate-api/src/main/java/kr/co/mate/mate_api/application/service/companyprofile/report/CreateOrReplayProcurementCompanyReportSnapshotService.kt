package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.out.companyprofile.BindProcurementCompanyReportUploadRequestCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** semantic fingerprint와 Idempotency-Key를 짧은 transaction에서 create/replay한다. */
@Service
class CreateOrReplayProcurementCompanyReportSnapshotService(
    private val snapshotPort: ProcurementCompanyReportSnapshotPersistencePort,
    private val clock: Clock,
) {
    /** 새 snapshot만 PROCESSING으로 CAS 전이하고 모든 기존 연결은 replay한다. */
    @Transactional
    fun createOrReplay(command: CreateOrReplayProcurementCompanyReportSnapshotCommand): CreateOrReplaySnapshotResult {
        snapshotPort.findUploadRequest(command.idempotencyKey)?.let { existing ->
            if (existing.fingerprint != command.fingerprint) idempotencyConflict()
            return CreateOrReplaySnapshotResult(requiredSnapshot(existing.snapshotId), replayed = true, shouldProcess = false)
        }

        val now = OffsetDateTime.now(clock)
        val candidateId = UUID.randomUUID()
        val inserted =
            snapshotPort.insertSnapshot(
                InsertProcurementCompanyReportSnapshotCommand(
                    snapshotId = candidateId,
                    source = SOURCE,
                    fingerprint = command.fingerprint,
                    originalFilename = command.originalFilename,
                    uploadedAt = now,
                ),
            )
        val snapshot =
            if (inserted) {
                requiredSnapshot(candidateId)
            } else {
                snapshotPort.findByFingerprint(command.fingerprint) ?: consistencyError()
            }

        val bound =
            snapshotPort.bindUploadRequest(
                BindProcurementCompanyReportUploadRequestCommand(
                    idempotencyKey = command.idempotencyKey,
                    snapshotId = snapshot.id,
                    fingerprint = command.fingerprint,
                    createdAt = now,
                ),
            )
        if (!bound) {
            val existing = snapshotPort.findUploadRequest(command.idempotencyKey) ?: consistencyError()
            if (existing.fingerprint != command.fingerprint) idempotencyConflict()
            return CreateOrReplaySnapshotResult(requiredSnapshot(existing.snapshotId), replayed = true, shouldProcess = false)
        }
        if (!inserted) return CreateOrReplaySnapshotResult(snapshot, replayed = true, shouldProcess = false)

        if (!snapshotPort.markProcessing(snapshot.id, ProcurementCompanyReportSnapshotStatus.RECEIVED, now)) {
            stateConflict()
        }
        return CreateOrReplaySnapshotResult(requiredSnapshot(snapshot.id), replayed = false, shouldProcess = true)
    }

    private fun requiredSnapshot(snapshotId: UUID): ProcurementCompanyReportSnapshotReadModel =
        snapshotPort.findById(snapshotId) ?: consistencyError()

    private fun idempotencyConflict(): Nothing = throw MateException(ProcurementCompanyReportErrorCode.IDEMPOTENCY_CONFLICT)

    private fun stateConflict(): Nothing = throw MateException(ProcurementCompanyReportErrorCode.SNAPSHOT_STATE_CONFLICT)

    private fun consistencyError(): Nothing = throw MateException(ProcurementCompanyReportErrorCode.SNAPSHOT_STATE_CONFLICT)

    private companion object {
        const val SOURCE = "G2B_REPORT"
    }
}

/** create/replay transaction에 필요한 안전한 metadata다. */
data class CreateOrReplayProcurementCompanyReportSnapshotCommand(
    val idempotencyKey: UUID,
    val fingerprint: ProcurementCompanyReportFingerprint,
    val originalFilename: String,
) {
    override fun toString(): String =
        "CreateOrReplayProcurementCompanyReportSnapshotCommand(idempotencyKey=$idempotencyKey, metadata=[REDACTED])"
}

/** 새 processing 소유 여부를 포함한 snapshot 결과다. */
data class CreateOrReplaySnapshotResult(
    val snapshot: ProcurementCompanyReportSnapshotReadModel,
    val replayed: Boolean,
    val shouldProcess: Boolean,
)
