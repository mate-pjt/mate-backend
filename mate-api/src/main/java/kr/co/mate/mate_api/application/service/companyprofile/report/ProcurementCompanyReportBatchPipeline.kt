package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.input.companyprofile.ReopenableProcurementCompanyReportUploadSource
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportBatchWriteResult
import kr.co.mate.mate_api.global.config.properties.ProcurementCompanyReportProperties
import kr.co.mate.mate_api.global.exception.ErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import org.springframework.stereotype.Service
import java.util.UUID

/** streaming parser event를 configured row batch로 제한해 validation과 독립 DB transaction에 전달한다. */
@Service
class ProcurementCompanyReportBatchPipeline(
    private val parser: ProcurementCompanyReportParser,
    private val accumulator: ProcurementCompanyReportBatchAccumulator,
    private val batchWriter: WriteProcurementCompanyReportObservationBatchService,
    private val properties: ProcurementCompanyReportProperties,
) {
    /** source 전체를 순차 처리하되 동시에 buffered하는 parser event 수를 batch size 이하로 유지한다. */
    fun process(
        snapshotId: UUID,
        source: ReopenableProcurementCompanyReportUploadSource,
    ): ProcurementCompanyReportIngestionSummary {
        val progress = MutableProgress()
        var batch = accumulator.startBatch(properties.batchSize)
        try {
            parser.parse(source) { event ->
                accumulator.accumulate(batch, event)
                progress.observeBufferedRowCount(batch.size)
                if (batch.size == properties.batchSize) {
                    flush(snapshotId, batch.finish(), progress)
                    batch = accumulator.startBatch(properties.batchSize)
                }
            }
            if (batch.size > 0) flush(snapshotId, batch.finish(), progress)
            return progress.snapshot()
        } catch (exception: ProcurementCompanyReportPipelineException) {
            throw exception
        } catch (exception: ProcurementCompanyReportParsingException) {
            throw ProcurementCompanyReportPipelineException(
                errorCode = exception.errorCode,
                failureCode = exception.failureCode,
                message = exception.message,
                committedSummary = progress.snapshot(),
            )
        } catch (exception: RuntimeException) {
            throw ProcurementCompanyReportPipelineException(
                errorCode = GlobalErrorCode.INTERNAL_SERVER_ERROR,
                failureCode = "BATCH_PREPARATION_FAILED",
                message = "보고서 batch를 준비할 수 없습니다.",
                committedSummary = progress.snapshot(),
            )
        }
    }

    private fun flush(
        snapshotId: UUID,
        batch: ProcurementCompanyReportObservationBatch,
        progress: MutableProgress,
    ) {
        val outcome =
            try {
                batchWriter.write(snapshotId, batch)
            } catch (exception: RuntimeException) {
                throw ProcurementCompanyReportPipelineException(
                    errorCode = GlobalErrorCode.INTERNAL_SERVER_ERROR,
                    failureCode = "OBSERVATION_WRITE_FAILED",
                    message = "보고서 관측값을 저장할 수 없습니다.",
                    committedSummary = progress.snapshot(),
                )
            }
        progress.add(outcome)
    }

    private class MutableProgress {
        private var totalRowCount: Int = 0
        private var successRowCount: Int = 0
        private var failureRowCount: Int = 0
        private var duplicateRowCount: Int = 0
        private var companyCount: Int = 0
        private var maxBufferedRowCount: Int = 0

        fun observeBufferedRowCount(bufferedRowCount: Int) {
            maxBufferedRowCount = maxOf(maxBufferedRowCount, bufferedRowCount)
        }

        fun add(outcome: ProcurementCompanyReportBatchWriteResult) {
            totalRowCount += outcome.totalRowCount
            successRowCount += outcome.successRowCount
            failureRowCount += outcome.failureRowCount
            duplicateRowCount += outcome.duplicateRowCount
            companyCount += outcome.newCompanyCount
        }

        fun snapshot() =
            ProcurementCompanyReportIngestionSummary(
                totalRowCount = totalRowCount,
                successRowCount = successRowCount,
                failureRowCount = failureRowCount,
                duplicateRowCount = duplicateRowCount,
                companyCount = companyCount,
                maxBufferedRowCount = maxBufferedRowCount,
            )
    }
}

/** committed batch outcome 누계와 실제 최대 buffered row 수다. */
data class ProcurementCompanyReportIngestionSummary(
    val totalRowCount: Int,
    val successRowCount: Int,
    val failureRowCount: Int,
    val duplicateRowCount: Int,
    val companyCount: Int,
    val maxBufferedRowCount: Int,
) {
    companion object {
        val EMPTY = ProcurementCompanyReportIngestionSummary(0, 0, 0, 0, 0, 0)
    }
}

/** pipeline 실패의 안전한 외부 오류와 이미 commit된 batch count를 보존한다. */
class ProcurementCompanyReportPipelineException(
    val errorCode: ErrorCode,
    val failureCode: String,
    override val message: String,
    val committedSummary: ProcurementCompanyReportIngestionSummary,
) : RuntimeException(message)
