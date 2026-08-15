package kr.co.mate.mate_api.application.service.companyprofile.report

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kr.co.mate.mate_api.application.port.input.companyprofile.IngestProcurementCompanyReportCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotReadModel
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class IngestProcurementCompanyReportServiceTest {
    private val registry = SimpleMeterRegistry()
    private val logger = LoggerFactory.getLogger(IngestProcurementCompanyReportService::class.java) as Logger
    private val appender = ListAppender<ILoggingEvent>()
    private val digestCalculator = mock(ProcurementCompanyReportDigestCalculator::class.java)
    private val createOrReplayService = mock(CreateOrReplayProcurementCompanyReportSnapshotService::class.java)
    private val batchPipeline = mock(ProcurementCompanyReportBatchPipeline::class.java)
    private val finalizer = mock(FinalizeProcurementCompanyReportSnapshotService::class.java)
    private val service =
        IngestProcurementCompanyReportService(
            digestCalculator,
            createOrReplayService,
            batchPipeline,
            finalizer,
            ProcurementCompanyReportMetrics(registry),
            Clock.fixed(Instant.parse("2026-08-14T00:00:00Z"), ZoneOffset.UTC),
        )

    @BeforeEach
    fun attachAppender() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detachAppender() {
        logger.detachAppender(appender)
        appender.stop()
    }

    @Test
    fun `replay는 streaming pipeline과 finalizer를 호출하지 않는다`() {
        val command = command()
        stubDigest(command)
        `when`(createOrReplayService.createOrReplay(anyCreateCommand()))
            .thenReturn(CreateOrReplaySnapshotResult(snapshot(PROCESSING_ID), replayed = true, shouldProcess = false))

        val result = service.ingest(command)

        assertThat(result.replayed).isTrue()
        verifyNoInteractions(batchPipeline, finalizer)
    }

    @Test
    fun `new snapshot은 digest create streaming pipeline finalize seam만 조합한다`() {
        val command = command()
        val summary = ProcurementCompanyReportIngestionSummary(1, 1, 0, 0, 1, 1)
        stubDigest(command)
        `when`(createOrReplayService.createOrReplay(anyCreateCommand()))
            .thenReturn(CreateOrReplaySnapshotResult(snapshot(PROCESSING_ID), replayed = false, shouldProcess = true))
        `when`(batchPipeline.process(PROCESSING_ID, command.uploadSource)).thenReturn(summary)
        `when`(finalizer.complete(PROCESSING_ID, summary))
            .thenReturn(
                snapshot(COMPLETED_ID, ProcurementCompanyReportSnapshotStatus.PROCESSED).copy(
                    totalRowCount = 1,
                    successRowCount = 1,
                    companyCount = 1,
                ),
            )

        val result = service.ingest(command)

        assertThat(result.snapshotId).isEqualTo(COMPLETED_ID)
        verify(digestCalculator).inspect(command.uploadSource)
        verify(createOrReplayService).createOrReplay(anyCreateCommand())
        verify(batchPipeline).process(PROCESSING_ID, command.uploadSource)
        verify(finalizer).complete(PROCESSING_ID, summary)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "success")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(appender.list.joinToString("\n") { it.formattedMessage })
            .contains(COMPLETED_ID.toString(), "status=PROCESSED", "successCount=1")
            .doesNotContain("UI-ADOAAA-010R", DIGEST, "UI-ADOAAA-010R.synthetic.csv", "1234567890")
    }

    @Test
    fun `digest stream failure는 raw 예외를 노출하지 않고 400 contract로 변환한다`() {
        val command = command()
        `when`(digestCalculator.inspect(command.uploadSource))
            .thenThrow(
                ProcurementCompanyReportParsingException(
                    ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                    "FILE_READ_FAILED",
                    "보고서 stream을 읽을 수 없습니다.",
                ),
            )

        val exception = assertThrows<MateException> { service.ingest(command) }

        assertThat(exception.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT)
        verifyNoInteractions(createOrReplayService, batchPipeline, finalizer)
        assertThat(
            registry
                .get("mate.procurement.company.report.ingests")
                .tag("outcome", "rejected")
                .counter()
                .count(),
        ).isEqualTo(1.0)
    }

    @Test
    fun `pipeline 실패는 committed summary를 한 번 계측하고 exception 원문을 로그에 남기지 않는다`() {
        val command = command()
        val committed = ProcurementCompanyReportIngestionSummary(7, 3, 2, 2, 2, 5)
        stubDigest(command)
        `when`(createOrReplayService.createOrReplay(anyCreateCommand()))
            .thenReturn(CreateOrReplaySnapshotResult(snapshot(PROCESSING_ID), replayed = false, shouldProcess = true))
        `when`(batchPipeline.process(PROCESSING_ID, command.uploadSource))
            .thenThrow(
                ProcurementCompanyReportPipelineException(
                    ProcurementCompanyReportErrorCode.INVALID_REPORT_FORMAT,
                    "SAFE_FAILURE",
                    SENSITIVE_EXCEPTION,
                    committed,
                ),
            )
        `when`(finalizer.fail(PROCESSING_ID, "SAFE_FAILURE", SENSITIVE_EXCEPTION, committed))
            .thenReturn(
                snapshot(PROCESSING_ID, ProcurementCompanyReportSnapshotStatus.FAILED).copy(
                    totalRowCount = 7,
                    successRowCount = 3,
                    failureRowCount = 2,
                    duplicateRowCount = 2,
                ),
            )

        assertThrows<MateException> { service.ingest(command) }

        assertThat(
            registry
                .get("mate.procurement.company.report.ingests")
                .tag("outcome", "failed")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "success")
                .counter()
                .count(),
        ).isEqualTo(3.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "failure")
                .counter()
                .count(),
        ).isEqualTo(2.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "duplicate")
                .counter()
                .count(),
        ).isEqualTo(2.0)
        assertThat(appender.list.joinToString("\n") { it.formattedMessage }).doesNotContain(SENSITIVE_EXCEPTION)
    }

    @Test
    fun `finalizer complete 실패도 이미 commit된 summary를 한 번 계측한다`() {
        val command = command()
        val committed = ProcurementCompanyReportIngestionSummary(8, 4, 1, 3, 2, 5)
        stubDigest(command)
        `when`(createOrReplayService.createOrReplay(anyCreateCommand()))
            .thenReturn(CreateOrReplaySnapshotResult(snapshot(PROCESSING_ID), replayed = false, shouldProcess = true))
        `when`(batchPipeline.process(PROCESSING_ID, command.uploadSource)).thenReturn(committed)
        `when`(finalizer.complete(PROCESSING_ID, committed)).thenThrow(IllegalStateException(SENSITIVE_EXCEPTION))

        assertThrows<IllegalStateException> { service.ingest(command) }

        assertThat(
            registry
                .get("mate.procurement.company.report.ingests")
                .tag("outcome", "failed")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "success")
                .counter()
                .count(),
        ).isEqualTo(4.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "failure")
                .counter()
                .count(),
        ).isEqualTo(1.0)
        assertThat(
            registry
                .get("mate.procurement.company.report.rows")
                .tag("result", "duplicate")
                .counter()
                .count(),
        ).isEqualTo(3.0)
        assertThat(appender.list.joinToString("\n") { it.formattedMessage })
            .contains("successCount=4", "failureCount=1", "duplicateCount=3", "exceptionType=IllegalStateException")
            .doesNotContain(SENSITIVE_EXCEPTION)
    }

    private fun stubDigest(command: IngestProcurementCompanyReportCommand) {
        `when`(digestCalculator.inspect(command.uploadSource))
            .thenReturn(ProcurementCompanyReportDigestInspection(DIGEST, 100, limitExceeded = false))
    }

    private fun command() =
        IngestProcurementCompanyReportCommand(
            idempotencyKey = UUID.randomUUID(),
            reportName = "UI-ADOAAA-010R",
            snapshotDate = LocalDate.of(2026, 8, 13),
            uploadSource = SyntheticProcurementCompanyReportFixture.source(),
        )

    private fun snapshot(
        id: UUID,
        status: ProcurementCompanyReportSnapshotStatus = ProcurementCompanyReportSnapshotStatus.PROCESSING,
    ) = ProcurementCompanyReportSnapshotReadModel(
        id = id,
        fingerprint = ProcurementCompanyReportFingerprint("UI-ADOAAA-010R", LocalDate.of(2026, 8, 13), DIGEST),
        status = status,
        totalRowCount = 0,
        successRowCount = 0,
        failureRowCount = 0,
        duplicateRowCount = 0,
        companyCount = 0,
    )

    private fun anyCreateCommand(): CreateOrReplayProcurementCompanyReportSnapshotCommand =
        any(CreateOrReplayProcurementCompanyReportSnapshotCommand::class.java)
            ?: CreateOrReplayProcurementCompanyReportSnapshotCommand(
                UUID.randomUUID(),
                ProcurementCompanyReportFingerprint("fallback", LocalDate.of(2026, 1, 1), DIGEST),
                "fallback.csv",
            )

    private companion object {
        const val DIGEST = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        const val SENSITIVE_EXCEPTION = "1234567890 raw report row amount 999999999"
        val PROCESSING_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000001")
        val COMPLETED_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")
    }
}
