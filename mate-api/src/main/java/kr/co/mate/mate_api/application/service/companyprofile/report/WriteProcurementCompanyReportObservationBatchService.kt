package kr.co.mate.mate_api.application.service.companyprofile.report

import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportBatchWriteResult
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportObservationWritePort
import kr.co.mate.mate_api.application.port.out.companyprofile.WriteProcurementCompanyReportObservationsCommand
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

/** parsing 밖의 독립 transaction에서 dedupe된 observation batch만 저장하는 application writer다. */
@Service
class WriteProcurementCompanyReportObservationBatchService(
    private val observationWritePort: ProcurementCompanyReportObservationWritePort,
    private val clock: Clock,
) {
    /** snapshot lifecycle 전이와 분리해 company, capability, certification, failure를 원자적으로 저장한다. */
    @Transactional
    fun write(
        snapshotId: UUID,
        batch: ProcurementCompanyReportObservationBatch,
    ): ProcurementCompanyReportBatchWriteResult =
        observationWritePort.write(
            WriteProcurementCompanyReportObservationsCommand(
                snapshotId = snapshotId,
                rows = batch.rows,
                failures = batch.failures,
                createdAt = OffsetDateTime.now(clock),
            ),
        )
}
