package kr.co.mate.mate_api.application.service.companyprofile.report

import io.micrometer.core.instrument.Timer
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportResult
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportUseCase
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportIngestionPolicy
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import kr.co.mate.mate_api.global.logging.AppLog
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

/** digest, create/replay, streaming batch pipeline과 finalizer만 순서대로 조합하는 ingestion coordinator다. */
@Service
class IngestProcurementCompanyReportService(
    private val digestCalculator: ProcurementCompanyReportDigestCalculator,
    private val createOrReplayService: CreateOrReplayProcurementCompanyReportSnapshotService,
    private val batchPipeline: ProcurementCompanyReportBatchPipeline,
    private val finalizer: FinalizeProcurementCompanyReportSnapshotService,
    private val metrics: ProcurementCompanyReportMetrics,
    clock: Clock,
) : IngestProcurementCompanyReportUseCase {
    private val ingestionPolicy = ProcurementCompanyReportIngestionPolicy(clock)

    override fun ingest(command: IngestProcurementCompanyReportCommand): IngestProcurementCompanyReportResult {
        val sample = metrics.start()
        var snapshotId: UUID? = null
        var committedSummary: ProcurementCompanyReportIngestionSummary? = null
        var recorded = false
        try {
            validateMetadata(command)
            val digestInspection = inspectUpload(command)
            val createResult =
                createOrReplayService.createOrReplay(
                    CreateOrReplayProcurementCompanyReportSnapshotCommand(
                        idempotencyKey = command.idempotencyKey,
                        fingerprint =
                            ProcurementCompanyReportFingerprint(
                                reportName = command.reportName.trim(),
                                snapshotDate = command.snapshotDate,
                                contentSha256 = digestInspection.contentSha256,
                            ),
                        originalFilename = ingestionPolicy.safeOriginalFilename(command.uploadSource.originalFilename),
                    ),
                )
            snapshotId = createResult.snapshot.id
            if (!createResult.shouldProcess) {
                val durationMillis = metrics.record(sample, ProcurementCompanyReportMetricOutcome.REPLAYED)
                recorded = true
                logResult(createResult.snapshot, ProcurementCompanyReportMetricOutcome.REPLAYED, durationMillis)
                return createResult.snapshot.toResult(digestInspection.digestPrefix, replayed = true)
            }

            if (digestInspection.limitExceeded) {
                val failed =
                    finalizer.fail(
                        createResult.snapshot.id,
                        "FILE_LIMIT_EXCEEDED",
                        "보고서 file 크기 제한을 초과했습니다.",
                        ProcurementCompanyReportIngestionSummary.EMPTY,
                    )
                val durationMillis = metrics.record(sample, ProcurementCompanyReportMetricOutcome.REJECTED)
                recorded = true
                logResult(failed, ProcurementCompanyReportMetricOutcome.REJECTED, durationMillis)
                throw MateException(ProcurementCompanyReportErrorCode.LIMIT_EXCEEDED)
            }

            val summary =
                try {
                    batchPipeline.process(createResult.snapshot.id, command.uploadSource)
                } catch (exception: ProcurementCompanyReportPipelineException) {
                    val failed =
                        try {
                            finalizer.fail(
                                createResult.snapshot.id,
                                exception.failureCode,
                                exception.message,
                                exception.committedSummary,
                            )
                        } catch (finalizationException: RuntimeException) {
                            recordPipelineFailure(
                                sample,
                                createResult.snapshot.id,
                                exception.committedSummary,
                                null,
                                finalizationException,
                            )
                            recorded = true
                            throw finalizationException
                        }
                    recordPipelineFailure(
                        sample,
                        createResult.snapshot.id,
                        exception.committedSummary,
                        failed,
                        exception,
                    )
                    recorded = true
                    throw MateException(exception.errorCode)
                }
            committedSummary = summary
            val completed = finalizer.complete(createResult.snapshot.id, summary)
            val outcome =
                if (completed.status == ProcurementCompanyReportSnapshotStatus.FAILED) {
                    ProcurementCompanyReportMetricOutcome.FAILED
                } else {
                    ProcurementCompanyReportMetricOutcome.PROCESSED
                }
            val durationMillis = metrics.record(sample, outcome, summary)
            recorded = true
            logResult(completed, outcome, durationMillis)
            return completed.toResult(digestInspection.digestPrefix, replayed = false)
        } catch (exception: RuntimeException) {
            if (!recorded) {
                val outcome =
                    if (snapshotId == null) {
                        ProcurementCompanyReportMetricOutcome.REJECTED
                    } else {
                        ProcurementCompanyReportMetricOutcome.FAILED
                    }
                val durationMillis = metrics.record(sample, outcome, committedSummary)
                AppLog.warn(
                    log,
                    "PROCUREMENT_COMPANY_REPORT_INGEST_FAILED",
                    "snapshotId=${snapshotId ?: "NONE"}, outcome=${outcome.tagValue}, " +
                        "successCount=${committedSummary?.successRowCount ?: 0}, " +
                        "failureCount=${committedSummary?.failureRowCount ?: 0}, " +
                        "duplicateCount=${committedSummary?.duplicateRowCount ?: 0}, durationMs=$durationMillis, " +
                        "exceptionType=${exception.javaClass.simpleName}",
                )
            }
            throw exception
        }
    }

    private fun logResult(
        snapshot: ProcurementCompanyReportSnapshotReadModel,
        outcome: ProcurementCompanyReportMetricOutcome,
        durationMillis: Long,
    ) {
        AppLog.info(
            log,
            "PROCUREMENT_COMPANY_REPORT_INGEST_COMPLETED",
            "snapshotId=${snapshot.id}, status=${snapshot.status}, outcome=${outcome.tagValue}, " +
                "successCount=${snapshot.successRowCount}, failureCount=${snapshot.failureRowCount}, " +
                "duplicateCount=${snapshot.duplicateRowCount}, durationMs=$durationMillis",
        )
    }

    private fun recordPipelineFailure(
        sample: Timer.Sample,
        snapshotId: UUID,
        summary: ProcurementCompanyReportIngestionSummary,
        failedSnapshot: ProcurementCompanyReportSnapshotReadModel?,
        exception: RuntimeException,
    ) {
        val durationMillis = metrics.record(sample, ProcurementCompanyReportMetricOutcome.FAILED, summary)
        if (failedSnapshot != null) {
            logResult(failedSnapshot, ProcurementCompanyReportMetricOutcome.FAILED, durationMillis)
        } else {
            AppLog.warn(
                log,
                "PROCUREMENT_COMPANY_REPORT_INGEST_FAILED",
                "snapshotId=$snapshotId, outcome=failed, successCount=${summary.successRowCount}, " +
                    "failureCount=${summary.failureRowCount}, duplicateCount=${summary.duplicateRowCount}, " +
                    "durationMs=$durationMillis, exceptionType=${exception.javaClass.simpleName}",
            )
        }
    }

    private fun validateMetadata(command: IngestProcurementCompanyReportCommand) {
        if (command.uploadSource.declaredSizeBytes?.let { it <= 0L } == true) {
            throw MateException(ProcurementCompanyReportErrorCode.INVALID_REQUEST)
        }
        try {
            ingestionPolicy.validateMetadata(command.reportName, command.snapshotDate)
        } catch (exception: IllegalArgumentException) {
            throw MateException(ProcurementCompanyReportErrorCode.INVALID_REQUEST)
        }
    }

    private fun inspectUpload(command: IngestProcurementCompanyReportCommand): ProcurementCompanyReportDigestInspection =
        try {
            digestCalculator.inspect(command.uploadSource)
        } catch (exception: ProcurementCompanyReportParsingException) {
            throw MateException(exception.errorCode)
        }

    private fun ProcurementCompanyReportSnapshotReadModel.toResult(
        digestPrefix: String,
        replayed: Boolean,
    ) = IngestProcurementCompanyReportResult(
        snapshotId = id,
        status = status,
        totalRowCount = totalRowCount,
        successRowCount = successRowCount,
        failureRowCount = failureRowCount,
        duplicateRowCount = duplicateRowCount,
        companyCount = companyCount,
        contentDigestPrefix = digestPrefix,
        replayed = replayed,
    )

    private companion object {
        val log = LoggerFactory.getLogger(IngestProcurementCompanyReportService::class.java)
    }
}
