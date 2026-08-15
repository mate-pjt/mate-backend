package kr.co.mate.mate_api.adapter.out.persistence.companyprofile

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.companyprofile.FinalizeProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.InsertProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportFingerprint
import kr.co.mate.mate_api.application.port.out.companyprofile.ProcurementCompanyReportSnapshotPersistencePort
import kr.co.mate.mate_api.application.service.companyprofile.report.CreateOrReplayProcurementCompanyReportSnapshotCommand
import kr.co.mate.mate_api.application.service.companyprofile.report.CreateOrReplayProcurementCompanyReportSnapshotService
import kr.co.mate.mate_api.application.service.companyprofile.report.CreateOrReplaySnapshotResult
import kr.co.mate.mate_api.domain.companyprofile.report.ProcurementCompanyReportSnapshotStatus
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.ProcurementCompanyReportErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class ProcurementCompanyReportSnapshotPersistenceAdapterTest {
    @Autowired
    private lateinit var createOrReplayService: CreateOrReplayProcurementCompanyReportSnapshotService

    @Autowired
    private lateinit var snapshotPort: ProcurementCompanyReportSnapshotPersistencePort

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Test
    fun `same key same fingerprint는 filename과 무관하게 replay하고 다른 fingerprint는 conflict다`() {
        val key = UUID.randomUUID()
        val fingerprint = fingerprint(uniqueReportName(), LocalDate.of(2026, 1, 1), 'a')

        val created = create(key, fingerprint, "first.csv")
        val replayed = create(key, fingerprint, "renamed.csv")
        val conflict =
            assertThrows<MateException> {
                create(key, fingerprint.copy(contentSha256 = sha('b')), "other.csv")
            }

        assertThat(created.shouldProcess).isTrue()
        assertThat(replayed.shouldProcess).isFalse()
        assertThat(replayed.snapshot.id).isEqualTo(created.snapshot.id)
        assertThat(conflict.errorCode).isEqualTo(ProcurementCompanyReportErrorCode.IDEMPOTENCY_CONFLICT)
    }

    @Test
    fun `different key same semantic fingerprint는 snapshot을 replay하고 ledger를 모두 연결한다`() {
        val fingerprint = fingerprint(uniqueReportName(), LocalDate.of(2026, 1, 2), 'c')

        val first = create(UUID.randomUUID(), fingerprint, "first.csv")
        val second = create(UUID.randomUUID(), fingerprint, "second.csv")

        assertThat(second.shouldProcess).isFalse()
        assertThat(second.snapshot.id).isEqualTo(first.snapshot.id)
        assertThat(ledgerCount(first.snapshot.id)).isEqualTo(2)
    }

    @Test
    fun `concurrent different keys for one fingerprint create one snapshot and bind both ledgers`() {
        val fingerprint = fingerprint(uniqueReportName(), LocalDate.of(2026, 1, 3), 'd')
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures =
                listOf(UUID.randomUUID(), UUID.randomUUID()).map { key ->
                    executor.submit<CreateOrReplaySnapshotResult> {
                        ready.countDown()
                        start.await(10, TimeUnit.SECONDS)
                        create(key, fingerprint, "concurrent.csv")
                    }
                }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()

            val results = futures.map { it.get(20, TimeUnit.SECONDS) }

            assertThat(results.map { it.snapshot.id }.distinct()).hasSize(1)
            assertThat(results.count { it.shouldProcess }).isEqualTo(1)
            assertThat(ledgerCount(results.first().snapshot.id)).isEqualTo(2)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `lifecycle CAS는 stale expected status를 거부한다`() {
        val snapshotId = insertProcessing(fingerprint(uniqueReportName(), LocalDate.of(2026, 1, 4), 'e'))
        val command = terminalCommand(snapshotId, ProcurementCompanyReportSnapshotStatus.PROCESSED)

        assertThat(snapshotPort.finalizeSnapshot(command)).isTrue()
        assertThat(snapshotPort.finalizeSnapshot(command)).isFalse()
        assertThat(snapshotPort.markProcessing(snapshotId, ProcurementCompanyReportSnapshotStatus.RECEIVED, NOW)).isFalse()
    }

    @Test
    fun `authoritative 조회는 더 최신 partial과 failed를 제외하고 PROCESSED만 반환한다`() {
        val reportName = uniqueReportName()
        val processed = insertProcessing(fingerprint(reportName, LocalDate.of(2026, 1, 5), 'f'))
        val partial = insertProcessing(fingerprint(reportName, LocalDate.of(2026, 1, 6), '1'))
        val failed = insertProcessing(fingerprint(reportName, LocalDate.of(2026, 1, 7), '2'))
        snapshotPort.finalizeSnapshot(terminalCommand(processed, ProcurementCompanyReportSnapshotStatus.PROCESSED))
        snapshotPort.finalizeSnapshot(terminalCommand(partial, ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED))
        snapshotPort.finalizeSnapshot(terminalCommand(failed, ProcurementCompanyReportSnapshotStatus.FAILED))

        val authoritative = snapshotPort.findLatestAuthoritative(reportName)

        assertThat(authoritative?.id).isEqualTo(processed)
        assertThat(authoritative?.status).isEqualTo(ProcurementCompanyReportSnapshotStatus.PROCESSED)
    }

    private fun create(
        key: UUID,
        fingerprint: ProcurementCompanyReportFingerprint,
        filename: String,
    ) = createOrReplayService.createOrReplay(
        CreateOrReplayProcurementCompanyReportSnapshotCommand(
            idempotencyKey = key,
            fingerprint = fingerprint,
            originalFilename = filename,
        ),
    )

    private fun insertProcessing(fingerprint: ProcurementCompanyReportFingerprint): UUID {
        val id = UUID.randomUUID()
        assertThat(
            snapshotPort.insertSnapshot(
                InsertProcurementCompanyReportSnapshotCommand(
                    snapshotId = id,
                    source = "G2B_REPORT",
                    fingerprint = fingerprint,
                    originalFilename = "synthetic.csv",
                    uploadedAt = NOW,
                ),
            ),
        ).isTrue()
        assertThat(snapshotPort.markProcessing(id, ProcurementCompanyReportSnapshotStatus.RECEIVED, NOW)).isTrue()
        return id
    }

    private fun terminalCommand(
        snapshotId: UUID,
        status: ProcurementCompanyReportSnapshotStatus,
    ): FinalizeProcurementCompanyReportSnapshotCommand {
        val failed = status == ProcurementCompanyReportSnapshotStatus.FAILED
        val partial = status == ProcurementCompanyReportSnapshotStatus.PARTIALLY_PROCESSED
        val totalRowCount =
            when {
                partial -> 2
                failed -> 0
                else -> 1
            }
        return FinalizeProcurementCompanyReportSnapshotCommand(
            snapshotId = snapshotId,
            expectedStatus = ProcurementCompanyReportSnapshotStatus.PROCESSING,
            terminalStatus = status,
            totalRowCount = totalRowCount,
            successRowCount = if (failed) 0 else 1,
            failureRowCount = if (partial) 1 else 0,
            duplicateRowCount = 0,
            companyCount = if (failed) 0 else 1,
            failureCode = if (failed) "TEST_FAILURE" else null,
            failureMessage = if (failed) "안전한 테스트 실패" else null,
            processedAt = NOW.plusSeconds(1),
        )
    }

    private fun ledgerCount(snapshotId: UUID): Int =
        requireNotNull(
            jdbc.queryForObject(
                "SELECT count(*) FROM procurement_company_report_upload_requests WHERE snapshot_id=?",
                Int::class.java,
                snapshotId,
            ),
        )

    private fun fingerprint(
        reportName: String,
        date: LocalDate,
        digestCharacter: Char,
    ) = ProcurementCompanyReportFingerprint(reportName, date, sha(digestCharacter))

    private fun uniqueReportName(): String = "report-${UUID.randomUUID()}"

    private fun sha(character: Char): String = character.toString().repeat(64)

    private companion object {
        val NOW: OffsetDateTime = OffsetDateTime.parse("2026-08-14T01:00:00Z")
    }
}
